package com.foodcreator.core

enum class Diet(val label: String) {
    VEGETARIEN("Végétarien"),
    VEGANE("Végane"),
    PESCETARIEN("Pescétarien"),
    SANS_PORC("Sans porc"),
    SANS_GLUTEN("Sans gluten"),
    SANS_LACTOSE("Sans lactose"),
    SANS_NOIX("Sans noix"),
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
data class Product(val name: String, val price: Double, val url: String?, val estimated: Boolean = false, val store: String = "")

data class PricedIngredient(val line: String, val product: Product?, val pantry: Boolean)

/** [store] : l'épicerie où tout est acheté; vide sans circulaire (prix estimés). */
data class Meal(val label: String, val recipe: Recipe, val ingredients: List<PricedIngredient>, val scale: Double, val store: String = "") {
    // shortcut: coût = prix des emballages × portions demandées / portions de la recette, pas de calcul au gramme.
    val cost: Double get() = ingredients.sumOf { it.product?.price ?: 0.0 } * scale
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
