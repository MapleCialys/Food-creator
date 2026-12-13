package com.foodcreator.core

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import java.util.Collections
import java.util.concurrent.atomic.AtomicInteger
import kotlin.random.Random

enum class Slot { MIDI, SOIR }

class Planner(
    private val recipes: RecipeProvider = WebRecipes(),
    private val prices: PriceSource = FlippPrices(),
    private val random: Random = Random.Default,
    /** Favoris et notes : les recettes aimées passent devant, celles notées 1 ou 2 étoiles ne reviennent plus. */
    private val journal: RecipeJournal = RecipeJournal(),
) {

    /** [count] idées de repas différentes, chacune dans le budget du repas si possible. */
    suspend fun options(
        p: Preferences, count: Int = 5, exclude: Set<String> = emptySet(), progress: (Int, Int) -> Unit = { _, _ -> },
    ): List<Meal> = plan(p, (1..count).map { "Idée $it" to Slot.SOIR }, p.budget, exclude, if (p.wish.isBlank()) 1 else 0, progress)

    /** 7 jours × midi et soir. [progress] reçoit (repas prêts, total). */
    suspend fun week(p: Preferences, progress: (Int, Int) -> Unit = { _, _ -> }): List<Meal> = plan(
        p, DAYS.flatMap { d -> Slot.entries.map { "$d ${it.name.lowercase()}" to it } }, p.budget / 14,
        rotateEvery = 2, progress = progress,
    ).let { meals -> withContext(Dispatchers.IO) { oneStore(meals, p) } }

    /** Un autre repas pour la case [i] de la semaine, acheté dans la même épicerie; null si rien d'autre n'est trouvé. */
    suspend fun replace(week: List<Meal>, i: Int, p: Preferences): Meal? {
        val old = week[i]
        val slot = if (old.label.endsWith(Slot.MIDI.name.lowercase())) Slot.MIDI else Slot.SOIR
        val meal = plan(p, listOf(old.label to slot), p.budget / 14, week.mapTo(HashSet()) { it.recipe.url }, rotateEvery = 0).firstOrNull()
            ?: return null
        return withContext(Dispatchers.IO) { price(meal.recipe, old.label, p.people, p.postalCode, old.store.ifEmpty { null }).also { it.nutrition } }
    }

    /** Toute la semaine dans l'épicerie où elle coûte le moins (un seul arrêt). */
    fun oneStore(meals: List<Meal>, p: Preferences): List<Meal> = prices.stores
        .map { s -> meals.map { price(it.recipe, it.label, p.people, p.postalCode, s) } }
        .let { weeks -> weeks.filter { w -> w.any { it.store.isNotEmpty() } }.ifEmpty { weeks } } // épiceries sans circulaire écartées
        .minByOrNull { week -> week.sumOf { it.cost } } ?: meals

    /** Un repas par case, en parallèle. Le thème tourne d'une case à l'autre ([rotateEvery] = 0 : toujours l'envie d'abord). */
    private suspend fun plan(
        p: Preferences, slots: List<Pair<String, Slot>>, perMeal: Double, exclude: Set<String> = emptySet(),
        rotateEvery: Int, progress: (Int, Int) -> Unit = { _, _ -> },
    ): List<Meal> = coroutineScope {
        val used = Collections.synchronizedSet(exclude.toMutableSet())
        val done = AtomicInteger()
        val (deals, themes) = withContext(Dispatchers.IO) {
            val deals = runCatching { prices.deals(p.postalCode) }.getOrDefault(emptyList())
            deals to Slot.entries.associateWith { themes(p, it, deals) }
        }
        val io = Dispatchers.IO.limitedParallelism(5) // 5 : les 5 idées en même temps, sans inonder les sites de requêtes
        fun fill(i: Int, rotate: Boolean): Meal? {
            val (label, slot) = slots[i]
            val list = themes.getValue(slot)
            val shift = if (!rotate) random.nextInt(list.size) else if (rotateEvery == 0) 0 else i / rotateEvery % list.size
            return (list.drop(shift) + list.take(shift))
                .firstNotNullOfOrNull { pick(it, label, slot, p, perMeal, used, wantDeals = if (deals.isEmpty()) 0 else GOOD_DEALS) }
                ?.also { it.nutrition } // estimée ici, en parallèle, plutôt qu'à l'affichage
        }
        val first = slots.indices.map { i -> async(io) { fill(i, rotate = true).also { progress(done.incrementAndGet(), slots.size) } } }.awaitAll()
        // Case restée vide (ses recettes prises en même temps par d'autres cases) : un second essai, thèmes dans un autre ordre.
        first.mapIndexed { i, m -> async(io) { m ?: fill(i, rotate = false) } }.awaitAll().filterNotNull()
    }

    /** Le repas acheté dans [store], ou sinon dans l'épicerie où il coûte le moins (à coût égal, celle qui a le plus de rabais). */
    fun price(recipe: Recipe, label: String, people: Int, postalCode: String = "", store: String? = null): Meal {
        // Lu une fois par ligne, pas une fois par épicerie.
        val lines = recipe.ingredients.map { line ->
            // null : garde-manger; NaN : quantité illisible (« 1 botte de coriandre »).
            Triple(line, Ingredients.keyword(line), if (Ingredients.isPantry(line)) null else Nutrition.grams(line) ?: Double.NaN)
        }
        return (store?.let(::listOf) ?: prices.stores).map { s ->
            val ingredients = lines.map { (line, keyword, grams) ->
                if (grams == null) PricedIngredient(line, null, pantry = true)
                else prices.find(keyword, postalCode, s).let { p ->
                    // Part utilisée du paquet; quantité ou format inconnus : le paquet entier, comme avant.
                    val used = (p?.grams ?: Fallback.packageGrams(keyword))?.let { pkg -> grams / pkg }?.takeIf { !it.isNaN() } ?: 1.0
                    PricedIngredient(line, p, pantry = false, cost = (p?.price ?: 0.0) * used)
                }
            }
            Meal(label, recipe, ingredients, people.toDouble() / (recipe.servings ?: 4),
                store = if (ingredients.any { it.product?.estimated == false }) s else "")
        }.let { all -> all.filter { it.store.isNotEmpty() }.ifEmpty { all } } // une épicerie sans circulaire n'a que des prix estimés
            .minWith(compareBy<Meal> { it.cost }.thenByDescending { it.deals })
    }

    /**
     * Recette du thème dans le budget qui a le plus d'ingrédients en rabais (on s'arrête dès [wantDeals]),
     * sinon la moins chère trouvée. Les recettes de l'utilisateur passent avant celles des sites.
     */
    private fun pick(theme: String, label: String, slot: Slot, p: Preferences, maxCost: Double, used: MutableSet<String>, wantDeals: Int): Meal? {
        // Ordre d'essai : mes recettes, puis les mieux notées, puis les autres au hasard.
        val urls = (journal.search(theme) + recipes.search(theme)).distinct().filterNot(journal::disliked)
            .shuffled(random).sortedByDescending { (if (MyRecipes.isMine(it)) 10 else 0) + (journal.score(it) ?: 3) }
        var best: Meal? = null
        var cheapest: Meal? = null
        var tries = 0
        // Les recettes écartées (régime, temps, type de plat) ne comptent pas dans les essais, jusqu'à MAX_LOADS pages lues.
        // Lire une page prend environ une seconde : on en lit 4 à la fois, quitte à en lire jusqu'à 3 pour rien.
        pages@ for (batch in urls.filter { it !in used }.take(MAX_LOADS).chunked(4)) {
            val loaded = batch.parallelStream().map { url -> journal.load(url) ?: recipes.load(url) }.collect(java.util.stream.Collectors.toList())
            for (r in loaded) {
                if (r == null) continue
                if (!Ingredients.allowed(r, p.diets, p.avoid)) continue
                if (p.maxMinutes != null && (r.minutes ?: 0) > p.maxMinutes) continue
                if (Equipment.needed(r).any { it in p.missing }) continue
                if (!fits(r, p, slot)) continue
                val meal = price(r, label, p.people, p.postalCode)
                if (meal.cost <= maxCost && (best == null || value(meal) > value(best))) best = meal
                if (cheapest == null || meal.cost < cheapest.cost) cheapest = meal
                if (best != null && best.deals >= wantDeals) break@pages
                if (++tries >= MAX_TRIES) break@pages
            }
        }
        return listOfNotNull(best, cheapest).firstOrNull { used.add(it.recipe.url) }
    }

    /** Type de plat voulu; en semaine, un plat le soir, et le midi un plat, une soupe ou une salade. */
    private fun fits(r: Recipe, p: Preferences, slot: Slot): Boolean = when {
        p.course != null -> r.course == p.course
        slot == Slot.SOIR -> r.course == Course.PLAT
        else -> r.course == Course.PLAT || Regex("soupe|potage|salade").containsMatchIn(Ingredients.normalize(r.category ?: ""))
    }

    /** Intérêt d'un repas : ses ingrédients en rabais, plus 1 pour 4 étoiles ou un favori, 2 pour 5 étoiles. */
    private fun value(m: Meal) = m.deals + ((journal.score(m.recipe.url) ?: 3) - 3).coerceAtLeast(0)

    private fun themes(p: Preferences, slot: Slot, deals: List<Product>): List<String> {
        val veg = Diet.VEGETARIEN in p.diets || Diet.VEGANE in p.diets
        val base = when {
            p.course == Course.ENTREE -> listOf("soupe", "salade", "entrée", "bouchées", "velouté", "tartare")
            p.course == Course.DESSERT -> listOf("gâteau", "tarte", "biscuits", "mousse", "crumble", "pouding", "muffins")
            slot == Slot.MIDI -> listOf("salade repas", "soupe repas", "wrap", "sandwich", "bol", "quiche", "pâtes")
            veg -> listOf("tofu", "lentilles", "pois chiches", "végétarien", "haricots noirs", "légumes rôtis")
            Diet.PESCETARIEN in p.diets -> listOf("saumon", "crevettes", "poisson", "tofu", "lentilles", "pâtes")
            else -> listOf("poulet", "boeuf haché", "porc", "saumon", "pâtes", "mijoté", "curry", "chili", "sauté", "tofu")
        }.filter { Diet.SANS_PORC !in p.diets || it != "porc" }.shuffled(random)
        // Aliments principaux en rabais cette semaine, cherchés avant les thèmes habituels.
        val banned = Ingredients.banned(p.diets) + p.avoid.map(Ingredients::normalize)
        val names = deals.map { Ingredients.normalize(it.name) }
        val onSale = MAIN.filter { food -> food !in banned && Regex("""(?<!\p{L})${food}s?(?!\p{L})""").let { re -> names.any(re::containsMatchIn) } }
        // Puis les aliments des recettes aimées, les plus fréquents d'abord.
        val liked = journal.likedFoods().filter { it !in banned }
        // Rabais et recettes aimées sont des aliments de plat principal : pas pour une entrée ou un dessert.
        val mains = if (p.course == null || p.course == Course.PLAT) onSale.shuffled(random) + liked else emptyList()
        return (listOf(p.wish.trim()).filter { it.isNotEmpty() } + mains + base).distinct()
    }

    companion object {
        const val MAX_TRIES = 6
        const val MAX_LOADS = 15
        /** Une recette avec autant d'ingrédients en rabais est prise sans chercher mieux. */
        const val GOOD_DEALS = 3
        /** Aliments assez importants pour bâtir un repas autour (forme normalisée, sans accents). */
        val MAIN = listOf("poulet", "boeuf", "porc", "dinde", "veau", "agneau", "jambon", "saucisse", "saumon", "crevette", "tilapia",
            "morue", "truite", "poisson", "tofu", "oeuf", "lentilles", "pois chiches", "haricots", "champignon", "brocoli",
            "chou-fleur", "courgette", "poivron", "epinards", "patate douce", "pomme de terre", "carotte", "chou", "aubergine", "courge")
        val DAYS = listOf("Lundi", "Mardi", "Mercredi", "Jeudi", "Vendredi", "Samedi", "Dimanche")

        /** Liste d'épicerie : un produit par ligne, avec les ingrédients qu'il couvre. */
        fun shoppingList(meals: List<Meal>): List<Pair<Product, List<String>>> = meals
            .flatMap { m -> m.ingredients.filter { it.product != null }.map { it.product!! to Ingredients.scale(it.line, m.scale) } }
            .groupBy({ it.first.name }, { it })
            .map { (_, items) -> items.first().first to items.map { it.second } }
            .sortedBy { it.first.name }
    }
}
