package com.foodcreator.core

import org.json.JSONArray
import org.json.JSONObject
import kotlin.random.Random

/**
 * Prix des circulaires de la semaine des épiceries [merchants], via Flipp (superc.ca et d'autres bloquent les programmes).
 * Un ingrédient absent de la circulaire, ou sans code postal, reçoit un prix moyen estimé marqué comme tel.
 */
// shortcut: API publique non documentée de Flipp, sans clé; si elle change, tout retombe sur les prix estimés.
class FlippPrices(
    override val stores: List<String> = STORES,
    private val fetch: (String) -> String = Http::text,
) : PriceSource {
    override val storeName = stores.joinToString(", ")
    private val flyers = HashMap<String, List<Product>>()

    /** Le moins cher, toutes épiceries confondues. */
    override fun find(keyword: String, postalCode: String): Product? = find(keyword, postalCode, null)

    // Chaque repas est prix dans les 6 épiceries : réponses et noms normalisés gardés pour ne pas tout refaire.
    private val found = java.util.concurrent.ConcurrentHashMap<String, Product>()
    private val names = java.util.concurrent.ConcurrentHashMap<String, String>()

    override fun find(keyword: String, postalCode: String, store: String?): Product? {
        val all = items(postalCode)
        if (all.isEmpty()) return Fallback.estimate(keyword) // hors ligne : pas gardé, on réessaiera
        return found.getOrPut("$postalCode\n$store\n$keyword") {
            val items = all.filter { store == null || it.store == store }
            val norm = { s: String -> names.getOrPut(s) { Ingredients.normalize(s) } }
            Ingredients.queries(keyword).firstNotNullOfOrNull { q -> match(items, q, foods(keyword), norm) } ?: Fallback.estimate(keyword)
        }
    }

    override fun deals(postalCode: String) = items(postalCode)

    /** Produits de la circulaire, lus une fois par code postal. Hors ligne : liste vide, et on réessaie au prochain appel. */
    private fun items(postalCode: String): List<Product> {
        val code = postalCode.uppercase().filter { it.isLetterOrDigit() }
        if (!POSTAL.matches(code)) return emptyList()
        // Verrou pendant le téléchargement : les repas cherchés en parallèle attendent la même circulaire.
        return synchronized(flyers) {
            flyers[code] ?: runCatching {
                val sid = (1..16).joinToString("") { Random.nextInt(10).toString() }
                // Une circulaire illisible est sautée : les autres épiceries gardent leurs prix.
                // Téléchargées en parallèle : une douzaine de circulaires, dont celle de Walmart, très longue.
                flyerIds(fetch("$API/data?locale=fr&postal_code=$code&sid=$sid"), stores).parallelStream().map { (id, store) ->
                    runCatching { parseItems(fetch("$API/flyers/$id/flyer_items?locale=fr&sid=$sid"), store) }.getOrDefault(emptyList())
                }.collect(java.util.stream.Collectors.toList()).flatten().takeIf { it.isNotEmpty() }!!
            }.getOrNull()?.also { flyers[code] = it } ?: emptyList()
        }
    }

    companion object {
        const val API = "https://flyers-ng.flippback.com/api/flipp"
        private val POSTAL = Regex("""[A-Z]\d[A-Z]\d[A-Z]\d""")
        /** Noms des épiceries tels que Flipp les écrit. */
        val STORES = listOf("Super C", "Maxi", "IGA", "Metro", "Walmart", "Provigo")

        /** Circulaires d'épicerie des [stores] dans la réponse de /data : (id, épicerie). */
        fun flyerIds(json: String, stores: List<String> = STORES): List<Pair<Long, String>> = JSONObject(json).optJSONArray("flyers").objects()
            .filter { "Groceries" in it.optJSONArray("categories").strings() }
            .mapNotNull { o -> stores.firstOrNull { it.equals(o.optString("merchant"), ignoreCase = true) }?.let { o.getLong("id") to it } }

        /** « bleuets | blueberries » à 3,99 → Product("bleuets", 3.99). Les articles sans prix (« 2 pour 5 $ ») sont ignorés. */
        fun parseItems(json: String, store: String = ""): List<Product> = JSONArray(json).objects().mapNotNull { o ->
            val price = o.optDouble("price").takeIf { it > 0 } ?: return@mapNotNull null
            val full = o.optString("name")
            val name = full.substringBefore(" | ").trim().ifEmpty { return@mapNotNull null }
            Product(name, price, null, store = store, grams = grams(full))
        }

        /** Format écrit dans le nom (souvent dans la partie anglaise) : « 227 g », « 2.5lb », « 162-200 G » (le plus petit), « 12 x 355 ml ». */
        // shortcut: un prix au lb sans format écrit (« poitrines de poulet ») prend le format type de Fallback.
        fun grams(name: String): Double? = SIZE.find(name)?.let { m ->
            val each = m.groupValues[2].replace(',', '.').toDouble() * when (m.groupValues[3].lowercase()) {
                "kg", "l" -> 1000.0
                "lb", "lbs" -> 454.0
                else -> 1.0
            }
            each * (m.groupValues[1].toIntOrNull() ?: 1)
        }?.takeIf { it > 0 }
        private val SIZE = Regex("""(?:(\d+)\s*[x×]\s*)?(\d+(?:[.,]\d+)?)(?:\s*-\s*\d+(?:[.,]\d+)?)?\s*(kg|g|ml|l|lbs?)(?![\p{L}])""", RegexOption.IGNORE_CASE)

        /**
         * Le moins cher des produits qui commencent par [query] (« pâte de tomates » n'est pas des tomates) et qui contiennent
         * tous les aliments [needed] de l'ingrédient complet (« côtes de dos de porc » ne remplace pas des côtes de veau),
         * sans être un aliment plus précis qui commence pareil (« lait » n'est pas du lait de coco, « pommes » pas des pommes de terre).
         */
        // shortcut: un prix au lb est pris tel quel (Flipp ne donne pas l'unité); passer aux catégories Flipp si ça gêne.
        fun match(items: List<Product>, query: String, needed: Set<String> = foods(query), normalize: (String) -> String = Ingredients::normalize): Product? {
            val start = Regex("""^${Regex.escape(query)}s?(?!\p{L})""")
            val q = singular(query)
            val other = FOOD_PATTERNS.map { singular(it.first) }.filter { it.startsWith("$q ") && it !in needed.map(::singular) }
            return items.filter { val n = normalize(it.name); start.containsMatchIn(n) && foods(n).containsAll(needed) && singular(n).let { s -> other.none { it in s } } }
                .minByOrNull { it.price }
        }

        /** « pommes de terre » → « pomme de terre » : chaque mot sans son s final. */
        private fun singular(text: String) = text.replace(PLURAL, "")
        private val PLURAL = Regex("""s(?!\p{L})""")

        /** Aliments connus nommés dans un texte normalisé. */
        fun foods(text: String): Set<String> = FOOD_PATTERNS.filter { it.second.containsMatchIn(text) }.mapTo(HashSet()) { it.first }

        /** Compilées une fois : foods() est appelé pour des milliers d'articles. */
        private val FOOD_PATTERNS by lazy {
            (Fallback.FOODS + Planner.MAIN).distinct().map { it to Regex("""(?<!\p{L})${Regex.escape(it)}s?(?!\p{L})""") }
        }

        private fun JSONArray?.objects() = if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it) }
        private fun JSONArray?.strings() = if (this == null) emptyList() else (0 until length()).map { optString(it) }
    }
}

object Fallback {
    // shortcut: prix moyens approximatifs d'une épicerie à escompte au Québec (2026); à remplacer si une épicerie expose une API.
    private val PRICES = linkedMapOf(
        "poulet" to 12.0, "boeuf" to 11.0, "porc" to 8.0, "veau" to 14.0, "agneau" to 16.0, "dinde" to 10.0, "jambon" to 5.0,
        "bacon" to 6.5, "saucisse" to 7.0, "saumon" to 14.0, "crevette" to 13.0, "thon" to 2.0, "poisson" to 10.0, "tofu" to 3.5,
        "oeuf" to 4.5, "lait de coco" to 2.5, "lait coco" to 2.5, "lait" to 5.5, "beurre" to 6.5, "creme" to 4.0, "fromage" to 7.0, "parmesan" to 7.0,
        "mozzarella" to 7.0, "cheddar" to 7.0, "feta" to 6.0, "yogourt" to 5.0, "riz" to 4.0, "pates" to 2.5, "spaghetti" to 2.5,
        "nouilles" to 3.0, "farine" to 5.0, "sucre" to 4.0, "pain" to 3.5, "tortilla" to 4.0, "quinoa" to 6.0, "avoine" to 5.0,
        "pois chiches" to 1.8, "lentilles" to 2.5, "haricots" to 1.8, "tomates en conserve" to 1.9, "pate de tomates" to 1.2,
        "bouillon" to 3.0, "sauce soya" to 4.0, "oignon" to 3.5, "ail" to 1.5, "carotte" to 2.5, "pomme de terre" to 5.0,
        "patate" to 5.0, "tomate" to 4.0, "poivron" to 2.5, "brocoli" to 3.0, "chou" to 3.0, "laitue" to 3.0, "epinards" to 4.0,
        "champignon" to 3.0, "courgette" to 2.0, "concombre" to 1.5, "celeri" to 2.5, "mais" to 1.8, "avocat" to 2.0,
        "citron" to 1.0, "lime" to 0.8, "pomme" to 5.0, "banane" to 1.6, "persil" to 2.0, "coriandre" to 2.0, "basilic" to 3.0,
        "miel" to 7.0, "moutarde" to 3.0, "mayonnaise" to 5.0, "ketchup" to 4.0, "vinaigre" to 3.0, "sirop d'erable" to 9.0,
        "noix" to 6.0, "amande" to 7.0, "arachide" to 4.0, "gingembre" to 2.0, "cumin" to 3.5, "paprika" to 3.5,
        "cari" to 3.5, "origan" to 3.5, "thym" to 3.0, "cannelle" to 3.5,
    )
    private const val DEFAULT = 4.0
    val FOODS: Set<String> get() = PRICES.keys

    // Format type (g ou ml) du paquet acheté au prix de PRICES, pour compter seulement la part utilisée.
    private val PACKAGES = mapOf(
        "poulet" to 1000, "boeuf" to 1000, "porc" to 1000, "veau" to 500, "agneau" to 500, "dinde" to 1000, "jambon" to 175,
        "bacon" to 375, "saucisse" to 500, "saumon" to 450, "crevette" to 340, "thon" to 170, "poisson" to 400, "tofu" to 454,
        "oeuf" to 600, "lait de coco" to 400, "lait coco" to 400, "lait" to 2000, "beurre" to 454, "creme" to 473, "fromage" to 400,
        "parmesan" to 200, "mozzarella" to 340, "cheddar" to 400, "feta" to 200, "yogourt" to 650, "riz" to 2000, "pates" to 900,
        "spaghetti" to 900, "nouilles" to 400, "farine" to 2500, "sucre" to 2000, "pain" to 675, "tortilla" to 450, "quinoa" to 900,
        "avoine" to 1000, "pois chiches" to 540, "lentilles" to 540, "haricots" to 540, "tomates en conserve" to 796,
        "pate de tomates" to 156, "bouillon" to 900, "sauce soya" to 500, "oignon" to 1360, "ail" to 150, "carotte" to 908,
        "pomme de terre" to 2270, "patate" to 2270, "tomate" to 600, "poivron" to 300, "brocoli" to 400, "chou" to 1500,
        "laitue" to 400, "epinards" to 300, "champignon" to 227, "courgette" to 400, "concombre" to 300, "celeri" to 700,
        "mais" to 341, "avocat" to 170, "citron" to 100, "lime" to 60, "pomme" to 1360, "banane" to 1000, "persil" to 60,
        "coriandre" to 60, "basilic" to 30, "miel" to 500, "moutarde" to 400, "mayonnaise" to 890, "ketchup" to 1000,
        "vinaigre" to 1000, "sirop d'erable" to 540, "noix" to 200, "amande" to 200, "arachide" to 400, "gingembre" to 150,
        "cumin" to 40, "paprika" to 40, "cari" to 40, "origan" to 20, "thym" to 20, "cannelle" to 40,
    )

    private fun key(keyword: String, keys: Set<String>) = keys.firstOrNull { keyword.startsWith(it) } ?: keys.firstOrNull { it in keyword }

    fun estimate(keyword: String): Product {
        val key = key(keyword, PRICES.keys)
        return Product(keyword, key?.let { PRICES.getValue(it) } ?: DEFAULT, null, estimated = true, grams = packageGrams(keyword))
    }

    /** Format type du paquet de cet aliment; null s'il n'est pas dans la table. */
    fun packageGrams(keyword: String): Double? = key(keyword, PACKAGES.keys)?.let { PACKAGES.getValue(it).toDouble() }
}
