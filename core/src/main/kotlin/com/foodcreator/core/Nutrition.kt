package com.foodcreator.core

/** Calories et protéines d'une portion. [source] : site qui les publie; null = estimées par l'app. */
data class NutritionFacts(val kcal: Int, val protein: Int, val source: String? = null)

/**
 * Estimation à partir des ingrédients : quantité convertie en grammes × valeurs pour 100 g, divisée par les portions.
 * shortcut: table d'aliments courants, densité de 1 g/ml pour les volumes; à remplacer par une base nutritive (Fichier
 * canadien sur les éléments nutritifs) si les écarts gênent.
 */
object Nutrition {
    private class Food(val kcal: Double, val protein: Double, val pieceGrams: Double? = null)

    // Valeurs crues ou telles qu'achetées, pour 100 g (arrondies, d'après les tables usuelles). Les clés plus précises
    // (« lait de coco », « beurre d'arachide ») passent avant les plus courtes grâce au tri par longueur.
    private val FOODS: List<Pair<String, Food>> = mapOf(
        "poitrine de poulet" to Food(120.0, 22.5, 200.0), "filet de poulet" to Food(120.0, 22.5, 150.0),
        "haut de cuisse" to Food(180.0, 18.0, 100.0), "pilon" to Food(170.0, 18.0, 110.0), "cuisse de poulet" to Food(200.0, 18.0, 250.0),
        "poulet" to Food(170.0, 19.0, 1500.0), "dinde" to Food(150.0, 20.0), "boeuf hache" to Food(250.0, 17.0),
        "boeuf" to Food(200.0, 20.0, 225.0), "steak" to Food(200.0, 21.0, 225.0), "porc hache" to Food(260.0, 17.0),
        "cotelette" to Food(200.0, 20.0, 150.0), "porc" to Food(200.0, 20.0), "veau" to Food(140.0, 20.0, 150.0),
        "agneau" to Food(280.0, 17.0, 120.0), "jambon" to Food(145.0, 21.0), "bacon" to Food(420.0, 13.0, 15.0),
        "merguez" to Food(300.0, 15.0, 50.0), "saucisse" to Food(300.0, 13.0, 75.0), "saumon" to Food(208.0, 20.0, 150.0),
        "thon" to Food(120.0, 26.0, 120.0), "crevette" to Food(85.0, 20.0, 15.0), "petoncle" to Food(70.0, 12.0, 20.0),
        "tilapia" to Food(96.0, 20.0, 150.0), "morue" to Food(82.0, 18.0, 150.0), "truite" to Food(140.0, 20.0, 150.0),
        "poisson" to Food(100.0, 20.0, 150.0), "tofu" to Food(145.0, 15.0, 450.0), "oeuf" to Food(143.0, 12.6, 50.0),
        "lentilles" to Food(350.0, 25.0), "pois chiches" to Food(364.0, 19.0), "pois" to Food(81.0, 5.4),
        "haricots verts" to Food(31.0, 1.8), "haricots" to Food(340.0, 22.0), "quinoa" to Food(368.0, 14.0),
        "riz" to Food(360.0, 7.0), "pates" to Food(360.0, 13.0), "spaghetti" to Food(360.0, 13.0), "nouilles" to Food(360.0, 12.0),
        "couscous" to Food(360.0, 13.0), "farine" to Food(364.0, 10.0), "fecule" to Food(380.0, 0.0), "chapelure" to Food(395.0, 13.0),
        "pain" to Food(265.0, 9.0, 30.0), "tortilla" to Food(300.0, 8.0, 45.0), "flocons d'avoine" to Food(380.0, 13.0),
        "lait de coco" to Food(200.0, 2.0, 400.0), "lait de beurre" to Food(40.0, 3.3), "babeurre" to Food(40.0, 3.3),
        "lait" to Food(50.0, 3.4), "creme sure" to Food(200.0, 2.4), "creme" to Food(300.0, 2.0),
        "beurre d'arachide" to Food(590.0, 25.0), "beurre" to Food(717.0, 0.9), "fromage a la creme" to Food(340.0, 6.0),
        "parmesan" to Food(430.0, 38.0), "mozzarella" to Food(300.0, 22.0), "cheddar" to Food(400.0, 25.0),
        "feta" to Food(265.0, 14.0), "ricotta" to Food(174.0, 11.0), "fromage" to Food(350.0, 24.0),
        "yogourt grec" to Food(100.0, 9.0), "yogourt" to Food(60.0, 3.5), "huile" to Food(884.0, 0.0),
        "sucre" to Food(387.0, 0.0), "cassonade" to Food(380.0, 0.0), "miel" to Food(304.0, 0.3), "sirop d'erable" to Food(260.0, 0.0),
        "mayonnaise" to Food(680.0, 1.0), "ketchup" to Food(100.0, 1.0), "sauce soya" to Food(53.0, 8.0), "sauce soja" to Food(53.0, 8.0),
        "pate de tomates" to Food(82.0, 4.3, 156.0), "concentre de tomates" to Food(82.0, 4.3, 140.0),
        "tomates en des" to Food(20.0, 1.0, 796.0), "tomates broyees" to Food(30.0, 1.4, 796.0), "sauce tomate" to Food(30.0, 1.4, 680.0),
        "bouillon" to Food(5.0, 0.5), "vin" to Food(85.0, 0.0), "patate douce" to Food(86.0, 1.6, 200.0),
        "pomme de terre" to Food(77.0, 2.0, 170.0), "patate" to Food(77.0, 2.0, 170.0), "echalote" to Food(72.0, 2.5, 30.0),
        "oignon" to Food(40.0, 1.1, 150.0), "ail" to Food(149.0, 6.4, 5.0), "carotte" to Food(41.0, 0.9, 70.0),
        "celeri" to Food(16.0, 0.7, 40.0), "tomate" to Food(18.0, 0.9, 120.0), "poivron" to Food(30.0, 1.0, 150.0),
        "brocoli" to Food(34.0, 2.8, 300.0), "chou-fleur" to Food(25.0, 1.9, 600.0), "chou" to Food(25.0, 1.3, 900.0),
        "epinards" to Food(23.0, 2.9), "champignon" to Food(22.0, 3.1, 18.0), "courgette" to Food(17.0, 1.2, 200.0),
        "concombre" to Food(15.0, 0.7, 300.0), "aubergine" to Food(25.0, 1.0, 400.0), "laitue" to Food(15.0, 1.4, 300.0),
        "mais" to Food(86.0, 3.3), "petits pois" to Food(81.0, 5.4), "courge" to Food(45.0, 1.0, 1000.0),
        "avocat" to Food(160.0, 2.0, 150.0), "citron" to Food(29.0, 1.1, 100.0), "lime" to Food(30.0, 0.7, 60.0),
        "pomme" to Food(52.0, 0.3, 180.0), "banane" to Food(89.0, 1.1, 120.0), "noix" to Food(650.0, 15.0),
        "amande" to Food(580.0, 21.0), "arachide" to Food(570.0, 26.0),
    ).entries.sortedByDescending { it.key.length }.map { it.key to it.value }
    // Compilées une fois : chaque ligne de chaque recette candidate passe ici.
    private val FOOD_PATTERNS = FOODS.map { (k, f) -> Triple(k, f, Regex("""(?<!\p{L})${k.split(' ').joinToString(" ") { Regex.escape(it) + "s?" }}(?!\p{L})""")) }

    // Grammes par unité; les volumes comptent 1 g/ml.
    private val UNITS = listOf(
        "kg" to 1000.0, "mg" to 0.001, "g" to 1.0, "grammes?" to 1.0, "ml" to 1.0, "cl" to 10.0, "dl" to 100.0, "litres?" to 1000.0,
        "l" to 1000.0, "lbs?" to 454.0, "oz" to 28.0, "tasses?" to 250.0,
        "c\\. a soupe" to 15.0, "c\\. a s\\.?" to 15.0, "cuilleres? a soupe" to 15.0, "cs" to 15.0,
        "c\\. a the" to 5.0, "c\\. a cafe" to 5.0, "c\\. a t\\.?" to 5.0, "cuilleres? a (?:the|cafe)" to 5.0, "cc" to 5.0,
        "pincees?" to 0.5,
    ).map { (u, g) -> Regex("""^(?:$u)(?![\p{L}])""") to g }
    private val QUANTITY = Regex("""^\s*(\d+(?:[.,]\d+)?(?:\s+[½¼¾⅓⅔])?|[½¼¾⅓⅔]|\d+/\d+)\s*(.*)$""")
    private val FRACTIONS = mapOf("½" to 0.5, "¼" to 0.25, "¾" to 0.75, "⅓" to 1.0 / 3, "⅔" to 2.0 / 3)

    private fun number(s: String): Double = s.trim().split(Regex("""\s+""")).sumOf { part ->
        FRACTIONS[part] ?: if ('/' in part) part.split('/').let { it[0].toDouble() / it[1].toDouble() } else part.replace(',', '.').toDouble()
    }

    // Légumineuses : sèches dans la table, mais une conserve est surtout de l'eau.
    private val CANNED = mapOf("lentilles" to Food(116.0, 9.0, 540.0), "pois chiches" to Food(140.0, 7.0, 540.0), "haricots" to Food(130.0, 8.0, 540.0))
    private val CANNED_WORDS = Regex("""conserve|boite|cuit|egoutt|rince""")

    /**
     * Aliment de la table nommé dans une ligne d'ingrédient. En français le nom principal vient en premier :
     * « pilons de poulet » est un pilon, pas un poulet entier. À égalité, la clé la plus longue (« lait de coco »).
     */
    private fun food(line: String): Food? {
        val kw = Ingredients.keyword(line)
        // Chaque mot peut être au pluriel : « poitrines de poulet » est une « poitrine de poulet ».
        val (key, food) = FOOD_PATTERNS.mapNotNull { (k, f, re) -> re.find(kw)?.let { Triple(it.range.first, k, f) } }.minWithOrNull(compareBy({ it.first }, { -it.second.length }))?.let { it.second to it.third } ?: return null
        return CANNED[key]?.takeIf { CANNED_WORDS.containsMatchIn(Ingredients.normalize(line)) } ?: food
    }

    /** Poids en grammes d'une ligne : « 500 g de… », « 2 tasses de… », « 3 oeufs » (poids moyen d'une pièce). */
    private fun grams(line: String, food: Food?): Double? {
        val m = QUANTITY.find(Ingredients.normalize(line).replace('\t', ' ')) ?: return null
        val qty = runCatching { number(m.groupValues[1]) }.getOrNull() ?: return null
        val rest = m.groupValues[2]
        val unit = UNITS.firstOrNull { (re, _) -> re.containsMatchIn(rest) }
        if (unit != null) return qty * unit.second
        // « 1 rôti de 1,5 kg », « 1 boîte de 540 ml » : le poids écrit plus loin dans la ligne vaut pour chaque pièce.
        val inner = Regex("""(\d+(?:[.,]\d+)?)\s*(kg|g|lbs?|ml|l)(?!\p{L})""").find(rest)
        val each = inner?.let { m -> m.groupValues[1].replace(',', '.').toDouble() * UNITS.first { (re, _) -> re.matches(m.groupValues[2]) }.second }
        return (each ?: food?.pieceGrams)?.let { qty * it }
    }

    /** Grammes (ou ml) d'une ligne d'ingrédient; null si la quantité n'est pas lisible. */
    fun grams(line: String): Double? = grams(Ingredients.normalize(line), food(Ingredients.normalize(line)))

    /** Par portion; null si moins de 60 % des ingrédients (hors garde-manger) sont reconnus. */
    fun estimate(recipe: Recipe): NutritionFacts? {
        // L'huile compte même si elle est au garde-manger, sauf celle de friture, qui reste dans la casserole.
        val counted = recipe.ingredients.map(Ingredients::normalize)
            .filter { (!Ingredients.isPantry(it) || "huile" in it) && "friture" !in it && "pour frire" !in it }
        if (counted.isEmpty()) return null
        var kcal = 0.0
        var protein = 0.0
        var known = 0
        for (line in counted) {
            val f = food(line) ?: continue
            val g = grams(line, f) ?: continue
            kcal += g * f.kcal / 100
            protein += g * f.protein / 100
            known++
        }
        if (known < counted.size * 0.6) return null
        val servings = (recipe.servings ?: 4).coerceAtLeast(1)
        return NutritionFacts((kcal / servings).toInt(), (protein / servings).toInt())
    }
}
