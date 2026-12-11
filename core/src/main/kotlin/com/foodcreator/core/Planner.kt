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
    private val prices: PriceSource = SuperCPrices(),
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
    )

    /** Un repas par case, en parallèle. Le thème tourne d'une case à l'autre ([rotateEvery] = 0 : toujours l'envie d'abord). */
    private suspend fun plan(
        p: Preferences, slots: List<Pair<String, Slot>>, perMeal: Double, exclude: Set<String> = emptySet(),
        rotateEvery: Int, progress: (Int, Int) -> Unit = { _, _ -> },
    ): List<Meal> = coroutineScope {
        val used = Collections.synchronizedSet(exclude.toMutableSet())
        val done = AtomicInteger()
        val deals = withContext(Dispatchers.IO) { runCatching { prices.deals(p.postalCode) }.getOrDefault(emptyList()) }
        val themes = Slot.entries.associateWith { themes(p, it, deals) }
        val io = Dispatchers.IO.limitedParallelism(4) // pour ne pas inonder les sites de requêtes
        slots.mapIndexed { i, (label, slot) ->
            async(io) {
                val list = themes.getValue(slot)
                val shift = if (rotateEvery == 0) 0 else i / rotateEvery % list.size
                (list.drop(shift) + list.take(shift))
                    .firstNotNullOfOrNull { pick(it, label, p, perMeal, used, wantDeals = if (deals.isEmpty()) 0 else GOOD_DEALS) }
                    .also { progress(done.incrementAndGet(), slots.size) }
            }
        }.awaitAll().filterNotNull()
    }

    fun price(recipe: Recipe, label: String, people: Int, postalCode: String = ""): Meal = Meal(
        label = label,
        recipe = recipe,
        ingredients = recipe.ingredients.map { line ->
            if (Ingredients.isPantry(line)) PricedIngredient(line, null, pantry = true)
            else PricedIngredient(line, prices.find(Ingredients.keyword(line), postalCode), pantry = false)
        },
        scale = people.toDouble() / (recipe.servings ?: 4),
    )

    /**
     * Recette du thème dans le budget qui a le plus d'ingrédients en rabais (on s'arrête dès [wantDeals]),
     * sinon la moins chère trouvée. Les recettes de l'utilisateur passent avant celles des sites.
     */
    private fun pick(theme: String, label: String, p: Preferences, maxCost: Double, used: MutableSet<String>, wantDeals: Int): Meal? {
        // Ordre d'essai : mes recettes, puis les mieux notées, puis les autres au hasard.
        val urls = (journal.search(theme) + recipes.search(theme)).distinct().filterNot(journal::disliked)
            .shuffled(random).sortedByDescending { (if (MyRecipes.isMine(it)) 10 else 0) + (journal.score(it) ?: 3) }
        var best: Meal? = null
        var cheapest: Meal? = null
        for (url in urls.filter { it !in used }.take(MAX_TRIES)) {
            val r = journal.load(url) ?: recipes.load(url) ?: continue
            if (!Ingredients.allowed(r, p.diets, p.avoid)) continue
            if (p.maxMinutes != null && (r.minutes ?: 0) > p.maxMinutes) continue
            if (p.course != null && r.course != p.course) continue
            val meal = price(r, label, p.people, p.postalCode)
            if (meal.cost <= maxCost && (best == null || value(meal) > value(best))) best = meal
            if (cheapest == null || meal.cost < cheapest.cost) cheapest = meal
            if (best != null && best.deals >= wantDeals) break
        }
        return listOfNotNull(best, cheapest).firstOrNull { used.add(it.recipe.url) }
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
        val onSale = MAIN.filter { food -> food !in banned && deals.any { Regex("""(?<!\p{L})${food}s?(?!\p{L})""").containsMatchIn(Ingredients.normalize(it.name)) } }
        // Puis les aliments des recettes aimées, les plus fréquents d'abord.
        val liked = journal.likedFoods().filter { it !in banned }
        // Rabais et recettes aimées sont des aliments de plat principal : pas pour une entrée ou un dessert.
        val mains = if (p.course == null || p.course == Course.PLAT) onSale.shuffled(random) + liked else emptyList()
        return (listOf(p.wish.trim()).filter { it.isNotEmpty() } + mains + base).distinct()
    }

    companion object {
        const val MAX_TRIES = 6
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
