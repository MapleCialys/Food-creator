package com.foodcreator.core

enum class Diet(val label: String) {
    VEGETARIEN("Végétarien"),
    VEGANE("Végane"),
    PESCETARIEN("Pescétarien"),
    SANS_PORC("Sans porc"),
    SANS_GLUTEN("Sans gluten"),
    SANS_LACTOSE("Sans lactose"),
    SANS_NOIX("Sans noix"),
    SANS_POISSON("Sans poisson"),
    SANS_FRUITS_DE_MER("Sans fruits de mer"),
    SANS_BOEUF("Sans bœuf"),
    SANS_OEUFS("Sans œufs"),
    SANS_SOYA("Sans soya"),
    SANS_ALCOOL("Sans alcool"),
}

/** Appareils qu'une recette peut demander; le four et la cuisinière sont tenus pour acquis. */
enum class Equipment(val label: String, words: String) {
    MIJOTEUSE("Mijoteuse", "mijoteuse|slow cooker|crock-pot"),
    MELANGEUR("Mélangeur", "melangeur|blender|mixeur"),
    ROBOT("Robot culinaire", "robot culinaire|robot de cuisine|robot menager|thermomix"),
    BATTEUR("Batteur électrique", "batteur|fouet electrique|robot patissier"),
    FRITEUSE_AIR("Friteuse à air", "friteuse a air|air fryer|airfryer"),
    AUTOCUISEUR("Autocuiseur", "autocuiseur|instant pot|cocotte-minute|multicuiseur"),
    BARBECUE("Barbecue", "barbecue|bbq");

    private val regex = Regex("""(?<!\p{L})(?:$words)s?(?!\p{L})""")

    companion object {
        /** Appareils nommés dans le titre ou les étapes. */
        // shortcut: mots-clés seulement; une recette qui offre la mijoteuse « en variante » est quand même écartée.
        fun needed(r: Recipe): Set<Equipment> = Ingredients.normalize(r.title + "\n" + r.steps.joinToString("\n"))
            .let { text -> entries.filterTo(HashSet()) { it.regex.containsMatchIn(text) } }
    }
}

enum class Course(val label: String) {
    ENTREE("Entrée"),
    PLAT("Plat"),
    DESSERT("Dessert");

    companion object {
        /** Catégorie schema.org du site (« Plats principaux », « Entrée »…). Accompagnement, sauce, boisson : null. */
        fun of(category: String): Course? = Ingredients.normalize(category).let { c ->
            when {
                Regex("dessert|gateau|biscuit|confiserie").containsMatchIn(c) -> DESSERT
                "plat" in c -> PLAT
                Regex("entree|soupe|potage|salade|amuse|aperitif").containsMatchIn(c) -> ENTREE
                else -> null
            }
        }
    }
}

data class Preferences(
    val people: Int,
    /** $ pour le repas (mode repas unique) ou pour toute la semaine (mode semaine). */
    val budget: Double,
    val diets: Set<Diet> = emptySet(),
    val avoid: List<String> = emptyList(),
    val maxMinutes: Int? = null,
    /** Envie libre (« poulet », « italien »...), utilisée comme recherche. */
    val wish: String = "",
    /** Code postal pour la circulaire de la succursale proche (A1A 1A1). Vide : prix estimés. */
    val postalCode: String = "",
    /** Seulement ce type de plat; null : pas de filtre (mode semaine). */
    val course: Course? = null,
    /** Appareils absents de la cuisine : les recettes qui en ont besoin sont écartées. */
    val missing: Set<Equipment> = emptySet(),
)

data class Recipe(
    val title: String,
    val url: String,
    val servings: Int?,
    val minutes: Int?,
    val ingredients: List<String>,
    val steps: List<String>,
    val image: String?,
    /** Valeurs publiées par le site, par portion. */
    val nutrition: NutritionFacts? = null,
    /** recipeCategory du site; null pour mes recettes. */
    val category: String? = null,
) {
    /** Sans catégorie (mes recettes, anciennes recettes gardées), c'est un plat. */
    val course: Course? get() = if (category == null) Course.PLAT else Course.of(category)
}

/** Produit à l'épicerie. [estimated] = prix de repli, absent de la circulaire. */
data class Product(val name: String, val price: Double, val url: String?, val estimated: Boolean = false, val store: String = "",
    /** Format du paquet en grammes (ou ml); null : inconnu. */
    val grams: Double? = null)

/** [cost] : part du prix du produit utilisée par la recette (quantité ÷ format); le prix entier si l'un des deux est inconnu. */
data class PricedIngredient(val line: String, val product: Product?, val pantry: Boolean, val cost: Double = product?.price ?: 0.0)

/** [store] : l'épicerie où tout est acheté; vide sans circulaire (prix estimés). */
data class Meal(val label: String, val recipe: Recipe, val ingredients: List<PricedIngredient>, val scale: Double, val store: String = "") {
    /** Coût des quantités utilisées (pas ce qu'on paie à la caisse : un paquet entamé reste à la maison). */
    val cost: Double get() = ingredients.sumOf { it.cost } * scale
    /** Calories et protéines par portion : celles du site, sinon estimées. */
    val nutrition: NutritionFacts? by lazy { recipe.nutrition ?: Nutrition.estimate(recipe) }
    /** Ingrédients dont le prix vient de la circulaire (en rabais cette semaine). */
    val deals: Int get() = ingredients.count { it.product?.estimated == false }
}

interface RecipeProvider {
    fun search(query: String): List<String>
    fun load(url: String): Recipe?
}

interface PriceSource {
    val storeName: String
    fun find(keyword: String, postalCode: String): Product?
    /** Épiceries comparées; un repas est acheté dans une seule. */
    val stores: List<String> get() = listOf(storeName)
    /** Prix dans [store] seulement (null : la moins chère). */
    fun find(keyword: String, postalCode: String, store: String?): Product? = find(keyword, postalCode)
    /** Produits en rabais cette semaine; vide si l'épicerie n'en publie pas. */
    fun deals(postalCode: String): List<Product> = emptyList()
}
