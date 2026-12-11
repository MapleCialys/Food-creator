package com.foodcreator.core

import org.json.JSONArray
import org.json.JSONObject

/** Recettes enregistrées par l'utilisateur, gardées en JSON par l'app. Leur adresse est « mes-recettes:<n> ». */
class MyRecipes(json: String = "[]") : RecipeProvider {
    private val recipes = JSONArray(json).let { a -> (0 until a.length()).map { recipeFromJson(a.getJSONObject(it)) } }.toMutableList()

    @Synchronized fun list(): List<Recipe> = recipes.toList()

    /** Ajoute la recette, ou remplace celle qui a la même adresse. Une recette sans adresse en reçoit une. */
    @Synchronized fun save(r: Recipe): Recipe {
        val saved = if (isMine(r.url)) r else r.copy(url = PREFIX + ((recipes.maxOfOrNull { it.url.removePrefix(PREFIX).toInt() } ?: 0) + 1))
        val i = recipes.indexOfFirst { it.url == saved.url }
        if (i >= 0) recipes[i] = saved else recipes += saved
        return saved
    }

    @Synchronized fun delete(url: String) { recipes.removeAll { it.url == url } }

    @Synchronized fun toJson(): String = JSONArray(recipes.map(::recipeToJson)).toString()

    /** Recettes dont le titre ou un ingrédient contient la recherche. */
    @Synchronized override fun search(query: String): List<String> {
        val q = Ingredients.normalize(query.trim())
        return recipes.filter { r -> q in Ingredients.normalize(r.title + "\n" + r.ingredients.joinToString("\n")) }.map { it.url }
    }

    @Synchronized override fun load(url: String) = recipes.firstOrNull { it.url == url }

    companion object {
        const val PREFIX = "mes-recettes:"
        fun isMine(url: String) = url.startsWith(PREFIX)

    }
}

internal fun recipeToJson(r: Recipe): JSONObject = JSONObject().put("title", r.title).put("url", r.url).put("servings", r.servings)
    .put("minutes", r.minutes).put("ingredients", JSONArray(r.ingredients)).put("steps", JSONArray(r.steps)).put("image", r.image)
    .put("nutrition", r.nutrition?.let { JSONObject().put("kcal", it.kcal).put("protein", it.protein).put("source", it.source) })
    .put("category", r.category)

internal fun recipeFromJson(o: JSONObject) = Recipe(
    title = o.getString("title"), url = o.getString("url"),
    servings = o.optInt("servings").takeIf { it > 0 }, minutes = o.optInt("minutes").takeIf { it > 0 },
    ingredients = o.getJSONArray("ingredients").let { a -> (0 until a.length()).map(a::getString) },
    steps = o.optJSONArray("steps")?.let { a -> (0 until a.length()).map(a::getString) } ?: emptyList(),
    image = o.optString("image").takeIf { o.has("image") && !o.isNull("image") && it.isNotBlank() },
    nutrition = o.optJSONObject("nutrition")?.let {
        NutritionFacts(it.getInt("kcal"), it.getInt("protein"), it.optString("source").takeIf { s -> !it.isNull("source") && s.isNotBlank() })
    },
    category = o.optString("category").takeIf { o.has("category") && !o.isNull("category") && it.isNotBlank() },
)
