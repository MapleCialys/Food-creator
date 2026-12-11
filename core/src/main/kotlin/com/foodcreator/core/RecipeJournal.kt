package com.foodcreator.core

import org.json.JSONArray
import org.json.JSONObject

/** Une recette retenue : mise en favori, choisie (date) et/ou notée de 1 à 5 étoiles. */
data class Saved(val recipe: Recipe, val favorite: Boolean = false, val rating: Int? = null, val chosenAt: Long? = null) {
    /** Goût connu : la note, sinon 4 pour un favori; null si rien ne l'indique. */
    val score: Int? get() = rating ?: if (favorite) 4 else null
    val liked: Boolean get() = (score ?: 0) >= 4
    val disliked: Boolean get() = (rating ?: 3) <= 2
}

/**
 * Carnet des recettes favorites, choisies et notées, gardé en JSON par l'app.
 * Comme source de recettes, il ne propose que celles qu'on a aimées.
 */
class RecipeJournal(json: String = "[]") : RecipeProvider {
    private val entries = JSONArray(json).let { a -> (0 until a.length()).map { fromJson(a.getJSONObject(it)) } }.toMutableList()

    @Synchronized fun list(): List<Saved> = entries.toList()
    @Synchronized operator fun get(url: String): Saved? = entries.firstOrNull { it.recipe.url == url }

    @Synchronized fun toggleFavorite(r: Recipe) = update(r) { it.copy(favorite = !it.favorite) }
    @Synchronized fun choose(r: Recipe, now: Long) = update(r) { it.copy(chosenAt = now) }
    /** Note de 1 à 5; noter une recette la compte comme choisie. Même note une 2e fois : la note est retirée. */
    @Synchronized fun rate(r: Recipe, stars: Int, now: Long) {
        require(stars in 1..5)
        update(r) { it.copy(rating = if (it.rating == stars) null else stars, chosenAt = it.chosenAt ?: now) }
    }

    /** Ce que l'utilisateur pense d'une recette, pour le planificateur. */
    @Synchronized fun score(url: String): Int? = get(url)?.score
    @Synchronized fun disliked(url: String): Boolean = get(url)?.disliked == true

    /** Aliments principaux des recettes aimées, du plus fréquent au moins fréquent. */
    @Synchronized fun likedFoods(): List<String> = entries.filter { it.liked }
        .flatMap { s -> Planner.MAIN.filter { food -> s.recipe.ingredients.any { food in Ingredients.normalize(it) } } }
        .groupingBy { it }.eachCount().entries.sortedByDescending { it.value }.map { it.key }

    @Synchronized override fun search(query: String): List<String> {
        val q = Ingredients.normalize(query.trim())
        return entries.filter { s -> s.liked && q in Ingredients.normalize(s.recipe.title + "\n" + s.recipe.ingredients.joinToString("\n")) }
            .sortedByDescending { it.score }.map { it.recipe.url }
    }

    @Synchronized override fun load(url: String): Recipe? = get(url)?.recipe

    @Synchronized fun toJson(): String = JSONArray(entries.map { s ->
        JSONObject().put("recipe", recipeToJson(s.recipe)).put("favorite", s.favorite).put("rating", s.rating).put("chosenAt", s.chosenAt)
    }).toString()

    /** Applique [change]; une entrée qui ne retient plus rien est retirée. */
    private fun update(r: Recipe, change: (Saved) -> Saved) {
        val i = entries.indexOfFirst { it.recipe.url == r.url }
        val next = change(if (i >= 0) entries[i] else Saved(r))
        val keep = next.favorite || next.rating != null || next.chosenAt != null
        when {
            i >= 0 && keep -> entries[i] = next
            i >= 0 -> entries.removeAt(i)
            keep -> entries += next
        }
    }

    private fun fromJson(o: JSONObject) = Saved(
        recipe = recipeFromJson(o.getJSONObject("recipe")), favorite = o.optBoolean("favorite"),
        rating = o.optInt("rating").takeIf { it in 1..5 }, chosenAt = o.optLong("chosenAt").takeIf { it > 0 },
    )
}
