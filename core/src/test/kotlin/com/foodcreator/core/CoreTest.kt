package com.foodcreator.core

import kotlinx.coroutines.runBlocking
import org.jsoup.Jsoup
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CoreTest {
    private fun res(name: String) = Jsoup.parse(javaClass.getResource("/$name")!!.readText(), "https://www.superc.ca/")

    @Test fun parsesJsonLdRecipe() {
        val r = JsonLd.parseRecipe(res("recipe.html"), "https://ex.com/r")!!
        assertEquals("Poulet au beurre & riz", r.title)
        assertEquals(4, r.servings)
        assertEquals(60, r.minutes)
        assertEquals(3, r.ingredients.size)
        assertEquals(listOf("Dorer le poulet.", "Ajouter la crème."), r.steps)
        assertEquals("https://ex.com/p.jpg", r.image)
    }

    @Test fun coursesAndTitles() {
        assertEquals(Course.PLAT, Course.of("Plats principaux"))
        assertEquals(Course.PLAT, Course.of("Plat principal"))
        assertEquals(Course.ENTREE, Course.of("Entrée"))
        assertEquals(Course.ENTREE, Course.of("Soupes"))
        assertEquals(Course.DESSERT, Course.of("Desserts"))
        assertEquals(null, Course.of("Accompagnement"))
        val html = """<script type="application/ld+json">{"@type":"Recipe","name":"Flan : la meilleure recette",
            "recipeCategory":"Dessert","recipeIngredient":["2 oeufs"]}</script>"""
        val r = JsonLd.parseRecipe(Jsoup.parse(html), "https://www.marmiton.org/r")!!
        assertEquals("Flan", r.title)
        assertEquals(Course.DESSERT, r.course)
        assertEquals(r, recipeFromJson(recipeToJson(r)))
        assertEquals(Course.PLAT, r.copy(category = null).course)
    }

    @Test fun extractsKeywords() {
        assertEquals("poitrines de poulet", Ingredients.keyword("500 g (1 lb) de poitrines de poulet, en cubes"))
        assertEquals("creme", Ingredients.keyword("1 tasse (250 ml) de crème 35 %"))
        assertEquals("oignons haches", Ingredients.keyword("2 gros oignons hachés"))
        assertEquals("ail", Ingredients.keyword("2 gousses d'ail, hachées"))
        assertEquals("huile d'olive", Ingredients.keyword("30 ml (2 c. à soupe) d’huile d’olive"))
        assertEquals(listOf("poitrines de poulet", "poitrines"), Ingredients.queries("poitrines de poulet"))
    }

    @Test fun pantryAndScale() {
        assertTrue(Ingredients.isPantry("Sel et poivre"))
        assertTrue(Ingredients.isPantry("30 ml d'huile d'olive"))
        assertTrue(Ingredients.isPantry("Persil, au goût"))
        assertFalse(Ingredients.isPantry("1 oignon"))
        assertEquals("1000 g (2 lb) de boeuf", Ingredients.scale("500 g (1 lb) de boeuf", 2.0))
        assertEquals("3 tasse de crème 35 %", Ingredients.scale("1 1/2 tasse de crème 35 %", 2.0))
        assertEquals("0,5 oignon", Ingredients.scale("1 oignon", 0.5))
    }

    private fun recipe(vararg ing: String) = Recipe("t", "u", 4, 30, ing.toList(), emptyList(), null)

    @Test fun dietFilters() {
        val curry = recipe("1 boîte de lait de coco", "200 g de tofu")
        assertTrue(Ingredients.allowed(curry, setOf(Diet.VEGANE, Diet.SANS_LACTOSE), emptyList()))
        assertFalse(Ingredients.allowed(recipe("2 poitrines de poulet"), setOf(Diet.VEGETARIEN), emptyList()))
        assertTrue(Ingredients.allowed(recipe("1 laitue"), setOf(Diet.SANS_LACTOSE), emptyList()))
        val pb = recipe("60 ml de beurre d'arachide")
        assertTrue(Ingredients.allowed(pb, setOf(Diet.SANS_LACTOSE), emptyList()))
        assertFalse(Ingredients.allowed(pb, setOf(Diet.SANS_NOIX), emptyList()))
        assertTrue(Ingredients.allowed(recipe("30 ml de pâte de tomates"), setOf(Diet.SANS_GLUTEN), emptyList()))
        assertFalse(Ingredients.allowed(recipe("250 g de pâtes"), setOf(Diet.SANS_GLUTEN), emptyList()))
        assertFalse(Ingredients.allowed(recipe("1 Coriandre fraîche"), emptySet(), listOf("coriandre")))
        val shrimp = recipe("300 g de crevettes")
        assertTrue(Ingredients.allowed(shrimp, setOf(Diet.SANS_POISSON), emptyList()))
        assertFalse(Ingredients.allowed(shrimp, setOf(Diet.SANS_FRUITS_DE_MER), emptyList()))
        assertFalse(Ingredients.allowed(recipe("1 filet de saumon"), setOf(Diet.SANS_POISSON), emptyList()))
        assertFalse(Ingredients.allowed(recipe("2 œufs"), setOf(Diet.SANS_OEUFS), emptyList()))
        assertFalse(Ingredients.allowed(recipe("125 ml de vin blanc"), setOf(Diet.SANS_ALCOOL), emptyList()))
        assertTrue(Ingredients.allowed(recipe("15 ml de vinaigre de vin rouge", "1 c. à thé de gingembre"), setOf(Diet.SANS_ALCOOL), emptyList()))
        assertFalse(Ingredients.allowed(recipe("1 bloc de tofu"), setOf(Diet.SANS_SOYA), emptyList()))
        assertFalse(Ingredients.allowed(recipe("500 g de bœuf haché"), setOf(Diet.SANS_BOEUF), emptyList()))
    }

    @Test fun equipmentFromSteps() {
        val stew = recipe("1 kg de boeuf").copy(title = "Bœuf braisé", steps = listOf("Déposer dans la mijoteuse.", "Passer la sauce au mélangeur."))
        assertEquals(setOf(Equipment.MIJOTEUSE, Equipment.MELANGEUR), Equipment.needed(stew))
        assertEquals(emptySet(), Equipment.needed(recipe("1 oignon").copy(steps = listOf("Mélanger au fouet."))))
    }

    private val flippData = """{"flyers":[
        {"id":1,"merchant":"Super C","categories":["All Flyers","Groceries"]},
        {"id":2,"merchant":"Maxi","categories":["Groceries"]},
        {"id":3,"merchant":"Super C","categories":["Pharmacy"]}]}"""
    private val flippItems = """[
        {"name":"poitrines de poulet | chicken breasts","price":9.99},
        {"name":"bouillon de poulet | chicken broth","price":1.99},
        {"name":"laitue Boston | Boston lettuce","price":2.99},
        {"name":"lait 2 % Natrel | Natrel 2% milk","price":5.49},
        {"name":"pâte de tomates | tomato paste","price":1.25},
        {"name":"fromage 2 pour","price":null}]"""

    @Test fun readsFlyersFromFlipp() {
        assertEquals(listOf(1L to "Super C", 2L to "Maxi"), FlippPrices.flyerIds(flippData))
        val items = FlippPrices.parseItems(flippItems)
        assertEquals(5, items.size)
        assertEquals("poitrines de poulet", items[0].name)
        assertEquals(5.49, FlippPrices.match(items, "lait")!!.price) // pas la laitue
        assertEquals(null, FlippPrices.match(items, "tomates")) // pas la pâte de tomates
        assertEquals(null, FlippPrices.match(items, "poulet")) // ni le bouillon de poulet
        assertEquals(null, FlippPrices.match(items, "poitrines", needed = setOf("poulet", "dinde"))) // poitrines de dinde : pas de poulet
        val variants = listOf(Product("lait coco", 0.99, null), Product("lait de coco", 1.49, null), Product("pommes de terre", 3.99, null), Product("lait 2 %", 5.49, null))
        assertEquals(5.49, FlippPrices.match(variants, "lait")!!.price) // pas le lait de coco
        assertEquals(null, FlippPrices.match(variants, "pommes")) // pas les pommes de terre
        assertEquals(1.49, FlippPrices.match(variants, "lait de coco")!!.price)

        assertEquals(227.0, FlippPrices.grams("CHAMPIGNONS PC | WHOLE MUSHROOMS, 227 g"))
        assertEquals(1135.0, FlippPrices.grams("Tilapia 2.5lb"))
        assertEquals(162.0, FlippPrices.grams("CRAQUELINS CHRISTIE | CRACKERS, 162-200 G"))
        assertEquals(4260.0, FlippPrices.grams("Boisson gazeuse 12 x 355 ml"))
        assertEquals(1000.0, FlippPrices.grams("Amoretti wine 1l"))
        assertEquals(null, FlippPrices.grams("lait 2 % Natrel | Natrel 2% milk"))
        assertEquals(500.0, Nutrition.grams("500 g de poitrines de poulet"))
        assertEquals(10.0, Nutrition.grams("2 gousses d'ail"))
        assertEquals(null, Nutrition.grams("1 botte de coriandre"))

        val urls = java.util.Collections.synchronizedList(mutableListOf<String>()) // circulaires lues en parallèle
        // Maxi vend le poulet moins cher que Super C.
        val prices = FlippPrices { url -> urls += url; when { "/data?" in url -> flippData; "/flyers/2/" in url -> flippItems.replace("9.99", "8.49"); else -> flippItems } }
        assertEquals(8.49, prices.find("poitrines de poulet", "h2x 1y4")!!.price)
        assertEquals(9.99, prices.find("poitrines de poulet", "H2X1Y4", "Super C")!!.price)
        assertEquals("Super C", prices.find("poitrines de poulet", "H2X1Y4", "Super C")!!.store)
        assertTrue(prices.find("lentilles", "H2X1Y4")!!.estimated)
        assertEquals(3, urls.size) // circulaires lues une seule fois

        // Un repas est acheté dans une seule épicerie : la moins chère.
        val r = Recipe("Poulet", "u", 4, 20, listOf("500 g de poitrines de poulet", "250 ml de lait"), emptyList(), null)
        val meal = Planner(FakeRecipes(), prices).price(r, "Idée", 4, "H2X1Y4")
        assertEquals("Maxi", meal.store)
        // 500 g sur un paquet type de 1 kg, 250 ml sur 2 L (les noms Flipp de l'essai n'ont pas de format)
        assertEquals(8.49 * 500 / 1000 + 5.49 * 250 / 2000, meal.cost, 0.001)
        assertEquals(listOf("Maxi"), Planner(FakeRecipes(), prices).oneStore(listOf(meal), Preferences(4, 50.0, postalCode = "H2X1Y4")).map { it.store })
        assertTrue("postal_code=H2X1Y4" in urls[0])
    }

    @Test fun readsRicardoSearchApi() {
        val json = """{"status":"success","content":{"results":{"rows":[{"url":"5548-pate-au-poulet-le-meilleur"},{"url":"themes\/sante"}]}}}"""
        assertEquals(listOf("https://www.ricardocuisine.com/recettes/5548-pate-au-poulet-le-meilleur"), RecipeSite.ricardoLinks(json))
        assertEquals(listOf("Ricardo", "Marmiton"), RecipeSite.DEFAULTS.map { it.name })
    }

    @Test fun myRecipesSaveSearchAndReload() {
        val mine = MyRecipes()
        val a = mine.save(Recipe("Pâté chinois de maman", "", 6, 45, listOf("1 lb de boeuf haché", "1 boîte de maïs"), listOf("Monter."), null))
        val b = mine.save(Recipe("Soupe", "", null, null, listOf("2 carottes"), emptyList(), null))
        assertEquals(listOf("mes-recettes:1", "mes-recettes:2"), listOf(a.url, b.url))
        assertEquals(listOf(a.url), mine.search("boeuf"))
        mine.save(a.copy(title = "Pâté chinois"))
        mine.delete(b.url)
        val reloaded = MyRecipes(mine.toJson())
        assertEquals(listOf(a.copy(title = "Pâté chinois")), reloaded.list())
        assertEquals("mes-recettes:2", reloaded.save(b.copy(url = "")).url)
    }

    @Test fun prefersRecipesWithFlyerDeals() = runBlocking {
        // Seul le tofu est en circulaire : entre deux recettes dans le budget, celle au tofu gagne.
        val prices = object : PriceSource {
            override val storeName = "Test"
            override fun find(keyword: String, postalCode: String) = Product(keyword, 3.0, null, estimated = "tofu" !in keyword)
            override fun deals(postalCode: String) = listOf(Product("tofu ferme Sunrise", 2.5, null))
        }
        val options = Planner(FakeRecipes(), prices, Random(3)).options(Preferences(people = 4, budget = 50.0, postalCode = "H2X1Y4"))
        assertEquals(5, options.size)
        assertTrue(options.all { it.deals == 1 }, options.map { it.recipe.title }.toString())
    }

    @Test fun shoppingListTogglesAndReloads() {
        val r = Recipe("Poulet", "u1", 4, 20, listOf("1 kg de poulet", "1 oignon", "sel"), emptyList(), null)
        val meal = Planner(FakeRecipes(), FakePrices).price(r, "Idée 1", people = 2)
        val (poulet, oignon, sel) = meal.ingredients.map { ShoppingList.item(meal, it) }
        assertEquals("0,5 kg de poulet", poulet.text) // 2 personnes sur 4 portions
        assertEquals(null, sel.product) // garde-manger

        val list = ShoppingList()
        list.addAll(listOf(poulet, oignon, sel))
        list.toggle(sel)
        assertFalse(sel.key in list)
        list.addAll(listOf(poulet)) // pas de doublon
        assertEquals(2, list.list().size)
        assertEquals(15.0, list.remainingCost()) // poulet 12 + oignon 3
        list.setBought(poulet.key, true)
        assertEquals(3.0, list.remainingCost())

        val reloaded = ShoppingList(list.toJson())
        assertEquals(list.list(), reloaded.list())
        reloaded.removeBought()
        assertEquals(listOf(oignon), reloaded.list())
    }

    @Test fun journalRemembersFavoritesChoicesAndRatings() {
        val r = Recipe("Saumon miel", "https://ex.com/saumon", 4, 30, listOf("4 filets de saumon", "miel"), listOf("Cuire."), "https://ex.com/s.jpg")
        val j = RecipeJournal()
        j.toggleFavorite(r)
        assertEquals(4, j.score(r.url))
        assertEquals(listOf(r.url), j.search("saumon"))
        j.rate(r, 2, now = 1000)
        assertTrue(j.disliked(r.url))
        assertEquals(emptyList(), j.search("saumon")) // plus proposée
        j.rate(r, 5, now = 2000)
        assertEquals(listOf("saumon"), j.likedFoods())

        val reloaded = RecipeJournal(j.toJson())
        assertEquals(Saved(r, favorite = true, rating = 5, chosenAt = 1000), reloaded[r.url])
        reloaded.toggleFavorite(r); reloaded.rate(r, 5, now = 3000) // retire favori et note : reste « choisie »
        assertEquals(Saved(r, chosenAt = 1000), reloaded[r.url])
    }

    @Test fun plannerFollowsRatings() = runBlocking {
        val recipes = FakeRecipes()
        val journal = RecipeJournal()
        (1..40).forEach { i -> if (i != 7) journal.rate(recipes.load("u$i")!!, 1, now = 1) } // tout détesté sauf u7
        val options = Planner(recipes, FakePrices, Random(4), journal).options(Preferences(people = 4, budget = 50.0), count = 2)
        assertEquals(listOf("u7"), options.map { it.recipe.url })

        val fans = RecipeJournal().apply { rate(recipes.load("u12")!!, 5, now = 1) }
        val first = Planner(recipes, FakePrices, Random(5), fans).options(Preferences(people = 4, budget = 50.0), count = 1)
        assertEquals("u12", first.single().recipe.url) // 5 étoiles, essayée en premier
    }

    @Test fun estimatesCaloriesAndProtein() {
        // Lignes à la Ricardo (grammes d'abord) et à la Marmiton (pièces, cuillères), 4 portions.
        val r = Recipe("Poulet curry", "u", 4, 30, listOf(
            "600 g\t(1 ⅓ lb) de poitrines de poulet, en cubes", "2 oignons, hachés", "250 ml (1 tasse) de lait de coco",
            "1 tasse de riz", "2 c. à soupe d'huile d'olive", "Sel et poivre",
        ), emptyList(), null)
        val n = Nutrition.estimate(r)!!
        // poulet 720 + oignons 120 + coco 500 + riz 900 + huile 265 = 2505 kcal / 4; protéines 135 + 3,3 + 5 + 17,5 = 160,8 / 4
        assertEquals(626, n.kcal)
        assertEquals(40, n.protein)
        assertEquals(null, n.source)
        // Trop d'ingrédients inconnus : pas d'estimation plutôt qu'un chiffre trompeur.
        assertEquals(null, Nutrition.estimate(r.copy(ingredients = listOf("1 kg de poulet", "1 truc mystère", "2 machins", "3 bidules"))))
        // Le nom principal d'abord : 8 pilons (880 g), pas 8 poulets entiers; lentilles sèches vs en conserve.
        val one = { line: String -> Nutrition.estimate(r.copy(servings = 1, ingredients = listOf(line)))!! }
        assertEquals(1496, one("8 pilons de poulet avec os et peau").kcal)
        assertEquals(560, one("160 g de lentilles du Puy sèches").kcal)
        assertEquals(626, one("1 boîte de 540 ml de lentilles, rincées et égouttées").kcal)
        assertEquals(3000, one("1 rôti de boeuf de 1,5 kg").kcal)
    }

    @Test fun recipesReadOnceThenCached() {
        val html = """<script type="application/ld+json">{"@type":"Recipe","name":"Chili","recipeIngredient":["1 lb boeuf haché"]}</script>"""
        var fetches = 0
        val web = WebRecipes(sites = emptyList(), fetch = { fetches++; Jsoup.parse(html) })
        assertEquals("Chili", web.load("https://ex.com/chili")!!.title)
        web.load("https://ex.com/chili")
        assertEquals(1, fetches)
        // Prochaine ouverture : relue du cache, sans Internet.
        val again = WebRecipes(sites = emptyList(), fetch = { error("hors ligne") }, cached = { web.cacheJson() })
        assertEquals(listOf("1 lb boeuf haché"), again.load("https://ex.com/chili")!!.ingredients)
        assertEquals(null, WebRecipes(sites = emptyList(), fetch = { error("hors ligne") }, cached = { "abîmé" }).load("https://ex.com/chili"))
    }

    @Test fun readsSiteNutrition() {
        val html = """<script type="application/ld+json">{"@type":"Recipe","name":"Filet de poulet au curry","recipeYield":"4 personnes",
            "recipeIngredient":["4 filets de poulet"],"nutrition":{"@type":"NutritionInformation","calories":"325 calories","proteinContent":"50 g"}}</script>"""
        val r = JsonLd.parseRecipe(Jsoup.parse(html), "https://www.marmiton.org/recettes/recette_x.aspx")!!
        assertEquals(NutritionFacts(325, 50, "marmiton.org"), r.nutrition)
        assertEquals(r.nutrition, MyRecipes().also { it.save(r.copy(url = "")) }.let { MyRecipes(it.toJson()) }.list().single().nutrition)
    }

    @Test fun flippFallsBackToEstimate() {
        val offline = FlippPrices { error("hors ligne") }
        assertTrue(offline.find("poitrines de poulet", "H2X1Y4")!!.estimated)
        val p = FlippPrices { error("pas d'appel sans code postal") }.find("poitrines de poulet", "")!!
        assertTrue(p.estimated)
        assertEquals(12.0, p.price)
    }

    private class FakeRecipes : RecipeProvider {
        val all = (1..40).associate { i ->
            val ing = if (i % 2 == 0) listOf("1 kg de poulet", "1 oignon") else listOf("1 bloc de tofu", "1 oignon")
            "u$i" to Recipe("R$i", "u$i", 4, 20, ing, listOf("Cuire."), null)
        }
        override fun search(query: String) = all.keys.toList()
        override fun load(url: String) = all[url]
    }

    private object FakePrices : PriceSource {
        override val storeName = "Test"
        override fun find(keyword: String, postalCode: String) = Product(keyword, if ("poulet" in keyword) 12.0 else 3.0, null)
    }

    @Test fun plansWeekWithinDietAndWithoutDuplicates() = runBlocking {
        val planner = Planner(FakeRecipes(), FakePrices, Random(1))
        val week = planner.week(Preferences(people = 2, budget = 150.0, diets = setOf(Diet.VEGETARIEN)))
        assertEquals(14, week.size)
        assertEquals(14, week.map { it.recipe.url }.toSet().size)
        assertTrue(week.all { m -> m.ingredients.none { "poulet" in it.line } })
        // bloc de tofu (450 g sur 454 g) à 3 $ + 1 oignon (150 g sur un sac de 1,36 kg) à 3 $, pour 2 personnes sur 4 portions
        assertEquals((3.0 * 450 / 454 + 3.0 * 150 / 1360) / 2, week.first().cost, 0.001)
        assertEquals(listOf("oignon", "tofu"), Planner.shoppingList(week).map { it.first.name })
    }

    @Test fun replacesOneMealOfTheWeek() = runBlocking {
        val planner = Planner(FakeRecipes(), FakePrices, Random(7))
        val p = Preferences(people = 2, budget = 150.0, diets = setOf(Diet.VEGETARIEN))
        val week = planner.week(p)
        val next = planner.replace(week, 3, p)!!
        assertEquals(week[3].label, next.label)
        assertTrue(next.recipe.url !in week.map { it.recipe.url })
        assertTrue(next.ingredients.none { "poulet" in it.line })
    }

    @Test fun weekHasOnlyMeals() = runBlocking {
        val base = FakeRecipes()
        val recipes = object : RecipeProvider by base {
            override fun load(url: String) = base.load(url)?.let { r ->
                val i = url.drop(1).toInt()
                r.copy(category = listOf("Sauce", "Soupes", null)[i % 3])
            }
        }
        val week = Planner(recipes, FakePrices, Random(6)).week(Preferences(people = 2, budget = 500.0))
        assertEquals(14, week.size)
        assertTrue(week.none { it.recipe.category == "Sauce" }, week.map { it.recipe.category }.toString())
        assertTrue(week.filter { it.label.endsWith("soir") }.all { it.recipe.course == Course.PLAT })
    }

    @Test fun fiveDistinctOptionsWithinBudget() = runBlocking {
        val options = Planner(FakeRecipes(), FakePrices, Random(2)).options(Preferences(people = 4, budget = 10.0), exclude = setOf("u1"))
        assertEquals(5, options.size)
        assertEquals(5, options.map { it.recipe.url }.toSet().size)
        assertTrue(options.none { it.recipe.url == "u1" })
        assertTrue(options.all { it.cost <= 10.0 }, options.map { it.cost }.toString())
    }
}
