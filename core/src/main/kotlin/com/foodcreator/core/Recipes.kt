package com.foodcreator.core

import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.parser.Parser
import java.net.URLEncoder
import java.time.Duration

object Http {
    private const val UA =
        "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0 Mobile Safari/537.36"

    fun get(url: String): Document =
        Jsoup.connect(url).userAgent(UA).header("Accept-Language", "fr-CA,fr;q=0.9").timeout(15_000).get()

    fun text(url: String): String =
        Jsoup.connect(url).userAgent(UA).ignoreContentType(true).timeout(15_000).execute().body()

    fun enc(q: String): String = URLEncoder.encode(q, "UTF-8")
}

/** Un site de cuisine : adresse de recherche + lecture des liens de recettes dans la réponse. */
class RecipeSite(val name: String, private val searchUrl: String, val recipeLinks: (String) -> List<String>) {
    fun searchUrl(query: String) = searchUrl.replace("{q}", Http.enc(query))

    companion object {
        // Les pages de recette de ces sites publient un bloc JSON-LD schema.org/Recipe.
        // Trois fois par jour est retiré : ses pages de recette n'ont pas ce bloc.
        val DEFAULTS = listOf(
            // La page de recherche de Ricardo est remplie en JavaScript; son API renvoie les mêmes résultats en JSON.
            RecipeSite("Ricardo", "https://www.ricardocuisine.com/api/search/?searchValue={q}", ::ricardoLinks),
            RecipeSite("Marmiton", "https://www.marmiton.org/recettes/recherche.aspx?aqt={q}") {
                htmlLinks(it, "https://www.marmiton.org/", Regex("""https://www\.marmiton\.org/recettes/recette_[\w-]+\.aspx"""))
            },
        )

        /** Lignes de l'API Ricardo : les recettes ont une adresse « 5548-pate-au-poulet », les thèmes non. */
        fun ricardoLinks(json: String): List<String> {
            val rows = JSONObject(json).optJSONObject("content")?.optJSONObject("results")?.optJSONArray("rows") ?: return emptyList()
            return (0 until rows.length()).mapNotNull { rows.optJSONObject(it)?.optString("url") }
                .filter { Regex("""\d+-[\w-]+""").matches(it) }
                .map { "https://www.ricardocuisine.com/recettes/$it" }
        }

        fun htmlLinks(html: String, base: String, recipeLink: Regex): List<String> = Jsoup.parse(html, base).select("a[href]")
            .map { it.absUrl("href").substringBefore('#').substringBefore('?') }
            .filter { recipeLink.matches(it) }
            .distinct()
    }
}

class WebRecipes(
    private val sites: List<RecipeSite> = RecipeSite.DEFAULTS,
    private val fetchText: (String) -> String = Http::text,
    private val fetch: (String) -> Document = Http::get,
    /** Recettes lues lors des ouvertures précédentes ([cacheJson]); lu au premier chargement, hors du fil de l'écran. */
    private val cached: () -> String = { "{}" },
) : RecipeProvider {
    // C'est la lecture des pages qui prend le temps : une recette lue une fois est gardée.
    // shortcut: jamais rafraîchie; effacer les données de l'app si un site corrige une recette.
    private val loaded: MutableMap<String, Recipe> by lazy {
        val map = LinkedHashMap<String, Recipe>()
        runCatching { JSONObject(cached()).let { o -> o.keys().forEach { map[it] = recipeFromJson(o.getJSONObject(it)) } } } // cache abîmé : on repart à vide
        java.util.Collections.synchronizedMap(map)
    }
    private val searches = java.util.concurrent.ConcurrentHashMap<String, List<String>>()

    /** Liens de toutes les sources, entrelacés pour varier les sites, gardés pour la session. Un site en panne est ignoré. */
    override fun search(query: String): List<String> = searches.getOrPut(query) {
        val perSite = sites.map { site -> runCatching { site.recipeLinks(fetchText(site.searchUrl(query))) }.getOrDefault(emptyList()) }
        (0 until (perSite.maxOfOrNull { it.size } ?: 0)).flatMap { i -> perSite.mapNotNull { it.getOrNull(i) } }
    }

    override fun load(url: String): Recipe? =
        loaded[url] ?: runCatching { JsonLd.parseRecipe(fetch(url), url) }.getOrNull()?.also { loaded[url] = it }

    /** Les [max] dernières recettes lues, à redonner à [cached] à la prochaine ouverture. */
    fun cacheJson(max: Int = 500): String = synchronized(loaded) {
        JSONObject().apply { loaded.entries.toList().takeLast(max).forEach { (url, r) -> put(url, recipeToJson(r)) } }.toString()
    }
}

/** Plusieurs sources de recettes : les recherches sont mises bout à bout, la première qui connaît l'adresse la charge. */
class CombinedRecipes(private val providers: List<RecipeProvider>) : RecipeProvider {
    override fun search(query: String) = providers.flatMap { runCatching { it.search(query) }.getOrDefault(emptyList()) }
    override fun load(url: String) = providers.firstNotNullOfOrNull { it.load(url) }
}

object JsonLd {
    fun parseRecipe(doc: Document, url: String): Recipe? = doc.select("script[type=application/ld+json]")
        .firstNotNullOfOrNull { s -> runCatching { findRecipe(JSONTokener(s.data()).nextValue()) }.getOrNull() }
        ?.let { toRecipe(it, url) }

    private fun findRecipe(v: Any?): JSONObject? = when (v) {
        is JSONArray -> (0 until v.length()).firstNotNullOfOrNull { findRecipe(v.get(it)) }
        is JSONObject -> if (strings(v.opt("@type")).any { it == "Recipe" }) v else findRecipe(v.opt("@graph"))
        else -> null
    }

    private fun toRecipe(o: JSONObject, url: String): Recipe? {
        val ingredients = strings(o.opt("recipeIngredient")).map(::clean).filter { it.isNotBlank() }
        if (ingredients.isEmpty()) return null
        val minutes = minutes(o.optString("totalTime"))
            ?: listOfNotNull(minutes(o.optString("prepTime")), minutes(o.optString("cookTime"))).takeIf { it.isNotEmpty() }?.sum()
        return Recipe(
            // Marmiton ajoute « : la meilleure recette » à tous ses titres.
            title = clean(o.optString("name")).replace(Regex("""\s*:\s*la meilleure recette\s*$""", RegexOption.IGNORE_CASE), ""),
            category = strings(o.opt("recipeCategory")).joinToString(", ").ifBlank { null },
            url = url,
            // « 6 portion(s) » plutôt que « 500 g » quand le site donne les deux; au-delà de 24, c'est un poids.
            servings = strings(o.opt("recipeYield")).sortedByDescending { Regex("""portion|personne|serving""").containsMatchIn(it.lowercase()) }
                .firstNotNullOfOrNull { Regex("""\d+""").find(it)?.value?.toInt()?.takeIf { n -> n in 1..24 } },
            minutes = minutes,
            ingredients = ingredients,
            steps = steps(o.opt("recipeInstructions")).map(::clean).filter { it.isNotBlank() },
            image = images(o.opt("image")).firstOrNull(),
            nutrition = o.optJSONObject("nutrition")?.let { n ->
                val kcal = Regex("""\d+""").find(n.optString("calories"))?.value?.toInt()
                val protein = Regex("""\d+""").find(n.optString("proteinContent"))?.value?.toInt()
                if (kcal != null && protein != null && kcal > 0) NutritionFacts(kcal, protein, url.substringAfter("://").substringBefore('/').removePrefix("www.")) else null
            },
        )
    }

    private fun steps(v: Any?): List<String> = when (v) {
        is String -> v.split(Regex("""\n+|(?<=\.)\s+(?=\d+\.\s)""")) // texte brut, parfois numéroté
        is JSONArray -> (0 until v.length()).flatMap { steps(v.get(it)) }
        is JSONObject -> if (v.has("itemListElement")) steps(v.opt("itemListElement")) else listOf(v.optString("text"))
        else -> emptyList()
    }

    private fun images(v: Any?): List<String> = when (v) {
        is String -> listOf(v)
        is JSONArray -> (0 until v.length()).flatMap { images(v.get(it)) }
        is JSONObject -> listOf(v.optString("url"))
        else -> emptyList()
    }

    private fun strings(v: Any?): List<String> = when (v) {
        is JSONArray -> (0 until v.length()).flatMap { strings(v.get(it)) }
        null, JSONObject.NULL -> emptyList()
        else -> listOf(v.toString())
    }

    private fun clean(s: String) = Jsoup.parse(Parser.unescapeEntities(s, false)).text().trim()

    internal fun minutes(iso: String): Int? = runCatching { Duration.parse(iso).toMinutes().toInt() }.getOrNull()?.takeIf { it > 0 }
}
