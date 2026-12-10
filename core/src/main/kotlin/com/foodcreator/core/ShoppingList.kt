package com.foodcreator.core

import org.json.JSONArray
import org.json.JSONObject

/** Un ingrédient ajouté à la liste de courses depuis une recette. [product] null : garde-manger ou produit inconnu. */
data class ShoppingItem(
    val key: String, val text: String, val recipe: String,
    val product: String?, val price: Double?, val deal: Boolean, val bought: Boolean = false,
)

/** Liste de courses de l'utilisateur, gardée en JSON par l'app. */
class ShoppingList(json: String = "[]") {
    private val items = JSONArray(json).let { a -> (0 until a.length()).map { fromJson(a.getJSONObject(it)) } }.toMutableList()

    @Synchronized fun list(): List<ShoppingItem> = items.toList()
    @Synchronized operator fun contains(key: String) = items.any { it.key == key }

    /** Ajoute l'ingrédient, ou le retire s'il y est déjà. */
    @Synchronized fun toggle(item: ShoppingItem) { if (!items.removeAll { it.key == item.key }) items += item }
    @Synchronized fun addAll(new: List<ShoppingItem>) { items += new.filter { n -> items.none { it.key == n.key } } }
    @Synchronized fun setBought(key: String, bought: Boolean) { items.replaceAll { if (it.key == key) it.copy(bought = bought) else it } }
    @Synchronized fun removeBought() { items.removeAll { it.bought } }
    @Synchronized fun clear() { items.clear() }

    /** Coût de ce qui reste à acheter, chaque produit compté une fois (comme la liste d'épicerie de la semaine). */
    @Synchronized fun remainingCost(): Double =
        items.filter { !it.bought && it.product != null }.distinctBy { it.product }.sumOf { it.price ?: 0.0 }

    @Synchronized fun toJson(): String = JSONArray(items.map { i ->
        JSONObject().put("key", i.key).put("text", i.text).put("recipe", i.recipe).put("product", i.product)
            .put("price", i.price).put("deal", i.deal).put("bought", i.bought)
    }).toString()

    companion object {
        /** L'ingrédient d'un repas, avec la quantité ajustée au nombre de personnes. */
        fun item(meal: Meal, ing: PricedIngredient) = ShoppingItem(
            key = meal.recipe.url + "\n" + ing.line,
            text = Ingredients.scale(ing.line, meal.scale),
            recipe = meal.recipe.title,
            product = ing.product?.name,
            price = ing.product?.price,
            deal = ing.product?.estimated == false,
        )

        private fun fromJson(o: JSONObject) = ShoppingItem(
            key = o.getString("key"), text = o.getString("text"), recipe = o.optString("recipe"),
            product = o.optString("product").takeIf { o.has("product") && !o.isNull("product") },
            price = o.optDouble("price").takeIf { !it.isNaN() }, deal = o.optBoolean("deal"), bought = o.optBoolean("bought"),
        )
    }
}
