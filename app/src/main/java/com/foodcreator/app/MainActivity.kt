package com.foodcreator.app

import android.app.Application
import android.content.Context
import android.graphics.BitmapFactory
import android.os.Bundle
import android.widget.Toast
import android.util.LruCache
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.foodcreator.core.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.filterNotNull
import kotlin.math.abs
import java.net.URL
import java.text.NumberFormat
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

sealed interface Screen {
    data object Home : Screen
    data class Form(val week: Boolean) : Screen
    data class Loading(val text: String) : Screen
    data class Options(val meals: List<Meal>, val prefs: Preferences, val seen: Set<String>) : Screen
    data class Week(val meals: List<Meal>, val prefs: Preferences) : Screen
    data class Detail(val meal: Meal) : Screen
    data class Shopping(val meals: List<Meal>) : Screen
    data class Error(val text: String) : Screen
    data object MyList : Screen
    data object Groceries : Screen
    data object Journal : Screen
    /** [recipe] null : nouvelle recette. */
    data class EditRecipe(val recipe: Recipe?) : Screen
}

class MainViewModel(app: Application) : AndroidViewModel(app) {
    private val file = app.filesDir.resolve("mes-recettes.json")
    private val myRecipes = MyRecipes(runCatching { file.readText() }.getOrDefault("[]"))
    private val settings = app.getSharedPreferences("popote", Context.MODE_PRIVATE)
    private val prices = FlippPrices()
    private val journal = RecipeJournal(settings.getString("carnet", "[]") ?: "[]")
    private val readFile = app.filesDir.resolve("recettes-lues.json")
    private val web = WebRecipes(cached = { runCatching { readFile.readText() }.getOrDefault("{}") })
    private val planner = Planner(CombinedRecipes(listOf(myRecipes, web)), prices, journal = journal)
    /** Favoris, recettes choisies et notes. */
    var saved by mutableStateOf(journal.list())
        private set

    fun toggleFavorite(r: Recipe) = editJournal { toggleFavorite(r) }
    fun choose(r: Recipe) = editJournal { choose(r, System.currentTimeMillis()) }
    fun rate(r: Recipe, stars: Int) = editJournal { rate(r, stars, System.currentTimeMillis()) }

    private fun editJournal(change: RecipeJournal.() -> Unit) {
        journal.change()
        saved = journal.list()
        settings.edit().putString("carnet", journal.toJson()).apply()
    }

    /** Ouvre une recette du carnet, avec les prix de la semaine pour le dernier nombre de personnes. */
    fun openSaved(r: Recipe) {
        go(Screen.Loading("Calcul des prix…"))
        viewModelScope.launch {
            val meal = withContext(Dispatchers.IO) { planner.price(r, "Carnet", settings.getInt("people", 2), postal) }
            replaceLoading(Screen.Detail(meal))
        }
    }
    var mine by mutableStateOf(myRecipes.list())
        private set
    /** Code postal retenu d'une fois à l'autre. */
    var postal by mutableStateOf(settings.getString("postal", "") ?: "")
        private set
    /** Produits de la circulaire qui sont des aliments connus, pour l'accueil; null : pas encore lus. */
    var deals by mutableStateOf<List<Product>?>(null)
        private set

    /** Numéro de la version publiée plus récente que celle installée; null : à jour ou pas de réseau. */
    var update by mutableStateOf<Int?>(null)
        private set

    init {
        loadDeals()
        viewModelScope.launch {
            val installed = androidx.core.content.pm.PackageInfoCompat.getLongVersionCode(app.packageManager.getPackageInfo(app.packageName, 0))
            update = withContext(Dispatchers.IO) {
                runCatching { org.json.JSONObject(Http.text(RELEASES)).getString("tag_name").removePrefix("build-").toInt() }.getOrNull()
            }?.takeIf { it > installed }
        }
    }

    private fun loadDeals() {
        val code = postal.takeIf { it.isNotBlank() } ?: return
        viewModelScope.launch {
            deals = withContext(Dispatchers.IO) { prices.deals(code) }.filter { FlippPrices.foods(Ingredients.normalize(it.name)).isNotEmpty() }
        }
    }

    /** Préférences et matériel choisis la dernière fois (un nom inconnu, d'une ancienne version, est ignoré). */
    val savedDiets get() = names("diets") { Diet.valueOf(it) }
    val savedMissing get() = names("missing") { Equipment.valueOf(it) }
    private fun <T> names(key: String, parse: (String) -> T) =
        settings.getStringSet(key, emptySet()).orEmpty().mapNotNullTo(HashSet()) { runCatching { parse(it) }.getOrNull() }

    private fun savePostal(code: String) {
        if (code == postal) return
        postal = code
        settings.edit().putString("postal", code).apply()
        deals = null
        loadDeals()
    }
    private var job: Job? = null
    val stack = mutableStateListOf<Screen>(Screen.Home)

    fun go(s: Screen) { stack += s }
    fun back() { if (stack.size > 1) stack.removeAt(stack.lastIndex) }
    /** Depuis le menu : repart de l'accueil, pour que Retour y ramène. */
    fun goFromHome(s: Screen) { stack.clear(); stack += Screen.Home; if (s != Screen.Home) stack += s }

    fun saveRecipe(r: Recipe) { myRecipes.save(r); persist(); back() }
    fun deleteRecipe(url: String) { myRecipes.delete(url); persist(); back() }

    private val shopping = ShoppingList(settings.getString("liste", "[]") ?: "[]")
    /** Liste de courses, cochée depuis le détail des recettes. */
    var groceries by mutableStateOf(shopping.list())
        private set

    fun toggleGrocery(item: ShoppingItem) = editGroceries { toggle(item) }
    fun addGroceries(items: List<ShoppingItem>) = editGroceries { addAll(items) }
    fun setBought(item: ShoppingItem, bought: Boolean) = editGroceries { setBought(item.key, bought) }
    fun removeBought() = editGroceries { removeBought() }
    fun clearGroceries() = editGroceries { clear() }
    fun groceriesCost() = shopping.remainingCost()

    private fun editGroceries(change: ShoppingList.() -> Unit) {
        shopping.change()
        groceries = shopping.list()
        settings.edit().putString("liste", shopping.toJson()).apply()
    }

    private fun persist() {
        mine = myRecipes.list()
        val json = myRecipes.toJson()
        viewModelScope.launch(Dispatchers.IO) { file.writeText(json) }
    }

    /** Case de la semaine en cours de remplacement; null : aucune. */
    var replacing by mutableStateOf<Int?>(null)
        private set

    fun replaceMeal(s: Screen.Week, i: Int) {
        if (replacing != null) return
        replacing = i
        viewModelScope.launch {
            val meal = runCatching { planner.replace(s.meals, i, s.prefs) }.getOrNull()
            replacing = null
            val at = stack.indexOf(s)
            if (meal != null && at >= 0) stack[at] = s.copy(meals = s.meals.toMutableList().also { it[i] = meal })
            else if (meal == null) Toast.makeText(getApplication(), "Aucun autre repas trouvé", Toast.LENGTH_SHORT).show()
        }
    }

    private fun replaceLoading(s: Screen) { if (stack.lastOrNull() is Screen.Loading) stack[stack.lastIndex] = s }

    fun generate(prefs: Preferences, week: Boolean, exclude: Set<String> = emptySet()) {
        savePostal(prefs.postalCode)
        settings.edit().putInt("people", prefs.people)
            .putStringSet("diets", prefs.diets.mapTo(HashSet()) { it.name })
            .putStringSet("missing", prefs.missing.mapTo(HashSet()) { it.name }).apply()
        go(Screen.Loading(if (week) "Préparation de la semaine…" else "Recherche de 5 idées de repas…"))
        job?.cancel()
        job = viewModelScope.launch {
            val progress = { done: Int, total: Int ->
                viewModelScope.launch { replaceLoading(Screen.Loading("${if (week) "Semaine" else "Idées"} : $done / $total repas")) }
                Unit
            }
            val result = runCatching {
                if (week) planner.week(prefs, progress).takeIf { it.isNotEmpty() }?.let { Screen.Week(it, prefs) }
                else planner.options(prefs, exclude = exclude, progress = progress).takeIf { it.isNotEmpty() }
                    ?.let { Screen.Options(it, prefs, exclude + it.map { m -> m.recipe.url }) }
            }.getOrNull()
            withContext(Dispatchers.IO) { runCatching { readFile.writeText(web.cacheJson()) } }
            replaceLoading(result ?: Screen.Error("Aucune recette trouvée. Vérifiez la connexion Internet ou assouplissez vos critères."))
        }
    }
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent { PopoteTheme { Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { App() } } }
    }
}

private const val RELEASES = "https://api.github.com/repos/MapleCialys/Food-creator/releases/latest"
private const val APK = "https://github.com/MapleCialys/Food-creator/releases/latest/download/FoodCreator.apk"

private val money: NumberFormat = NumberFormat.getCurrencyInstance(Locale.CANADA_FRENCH)
private fun Double.money() = money.format(this)

@Composable
fun App(vm: MainViewModel = viewModel()) {
    val screen = vm.stack.last()
    BackHandler(enabled = vm.stack.size > 1) { vm.back() }
    Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 20.dp, vertical = 16.dp)) {
        TopMenu(vm)
        when (screen) {
            Screen.Home -> Home(vm)
            is Screen.Form -> Form(screen.week, vm.postal, vm.savedDiets, vm.savedMissing) { vm.generate(it, screen.week) }
            is Screen.Loading -> Column(Modifier.fillMaxSize(), Arrangement.Center, Alignment.CenterHorizontally) {
                CircularProgressIndicator(); Spacer(Modifier.height(16.dp)); Text(screen.text, style = MaterialTheme.typography.titleMedium)
            }
            is Screen.Options -> Options(screen, vm)
            is Screen.Week -> WeekPlan(screen, vm)
            is Screen.Detail -> MealDetail(screen.meal, vm)
            Screen.Groceries -> Groceries(vm)
            Screen.Journal -> Journal(vm)
            is Screen.Shopping -> Shopping(screen.meals)
            Screen.MyList -> MyList(vm)
            is Screen.EditRecipe -> EditRecipe(screen.recipe, vm)
            is Screen.Error -> Column {
                Text(screen.text); Spacer(Modifier.height(16.dp)); Button({ vm.back() }) { Text("Retour") }
            }
        }
    }
}

/** Bouton menu en haut à droite de chaque écran : accès direct aux pages principales. */
@Composable
private fun TopMenu(vm: MainViewModel) = Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.TopEnd) {
    var open by remember { mutableStateOf(false) }
  Box { // le menu s'ouvre sous le bouton
    IconButton({ open = true }) { Icon(Menu, "Menu") }
    DropdownMenu(open, { open = false }) {
        val left = vm.groceries.count { !it.bought }
        listOf(
            "Accueil" to Screen.Home,
            "Un repas" to Screen.Form(week = false),
            "La semaine" to Screen.Form(week = true),
            (if (left > 0) "Ma liste de courses ($left)" else "Ma liste de courses") to Screen.Groceries,
            "Favoris et recettes choisies" to Screen.Journal,
            "Mes recettes" to Screen.MyList,
        ).forEach { (label, target) ->
            DropdownMenuItem({ Text(label) }, { open = false; vm.goFromHome(target) })
        }
    }
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Home(vm: MainViewModel) = Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(20.dp)) {
    val c = MaterialTheme.colorScheme
    Column(Modifier.padding(top = 24.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("Popote", style = MaterialTheme.typography.titleMedium, color = c.primary)
        Text("Qu'est-ce qu'on mange cette semaine ?", style = MaterialTheme.typography.headlineLarge)
    }
    vm.update?.let { build ->
        val uri = LocalUriHandler.current
        // Le navigateur télécharge l'APK; Android l'installe par-dessus (même signature), sans effacer les données.
        Button({ uri.openUri(APK) }, Modifier.fillMaxWidth().heightIn(min = 52.dp)) { Text("Mise à jour disponible (build $build) : installer") }
    }
    Surface(shape = MaterialTheme.shapes.medium, color = c.tertiaryContainer, contentColor = c.onTertiaryContainer) {
        Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            val deals = vm.deals
            when {
                vm.postal.isBlank() -> Text("Entre ton code postal dans « Un repas » ou « La semaine » pour voir les rabais de tes épiceries.")
                deals == null -> Text("Lecture des circulaires…")
                deals.isEmpty() -> Text("Circulaires indisponibles pour le moment : les prix seront estimés.")
                else -> {
                    Text("${deals.size} aliments en rabais dans ${deals.map { it.store }.distinct().size} épiceries", style = MaterialTheme.typography.titleMedium)
                    val main = deals.filter { d -> Planner.MAIN.any { it in Ingredients.normalize(d.name) } }.ifEmpty { deals }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        main.take(3).forEach { d ->
                            Pill("${d.name.replaceFirstChar { it.uppercase() }} ${d.price.money()}", c.surfaceContainerLowest, c.onTertiaryContainer, Modifier.widthIn(max = 240.dp))
                        }
                    }
                    Text("Circulaire de la semaine · ${vm.postal.uppercase()}", style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
    BigChoice("Un repas", "5 idées dans ton budget, avec photo", primary = true) { vm.go(Screen.Form(week = false)) }
    BigChoice("La semaine", "14 repas et la liste d'épicerie", primary = false) { vm.go(Screen.Form(week = true)) }
    HorizontalDivider(color = c.outlineVariant)
    ListItem(
        headlineContent = { Text("Favoris et recettes choisies", style = MaterialTheme.typography.titleMedium) },
        trailingContent = { Pill("${vm.saved.size}", c.primaryContainer, c.onPrimaryContainer) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        modifier = Modifier.clickable { vm.go(Screen.Journal) },
    )
    ListItem(
        headlineContent = { Text("Ma liste de courses", style = MaterialTheme.typography.titleMedium) },
        trailingContent = { Pill("${vm.groceries.count { !it.bought }}", c.primaryContainer, c.onPrimaryContainer) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        modifier = Modifier.clickable { vm.go(Screen.Groceries) },
    )
    ListItem(
        headlineContent = { Text("Mes recettes", style = MaterialTheme.typography.titleMedium) },
        trailingContent = { Pill("${vm.mine.size}", c.primaryContainer, c.onPrimaryContainer) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        modifier = Modifier.clickable { vm.go(Screen.MyList) },
    )
}

@Composable
private fun BigChoice(title: String, subtitle: String, primary: Boolean, onClick: () -> Unit) {
    val c = MaterialTheme.colorScheme
    Card(
        onClick, Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(
            containerColor = if (primary) c.primary else c.surfaceContainerLowest,
            contentColor = if (primary) c.onPrimary else c.onSurface,
        ),
        border = if (primary) null else BorderStroke(1.dp, c.outlineVariant),
    ) {
        Column(Modifier.padding(22.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(title, style = MaterialTheme.typography.headlineSmall)
            Text(subtitle, style = MaterialTheme.typography.bodyLarge, color = if (primary) c.primaryContainer else c.onSurfaceVariant)
        }
    }
}

/** Pastille arrondie : rabais, filtres, compteurs. */
@Composable
private fun Pill(text: String, container: Color, content: Color, modifier: Modifier = Modifier) =
    Surface(modifier, shape = CircleShape, color = container, contentColor = content) {
        Text(text, Modifier.padding(horizontal = 12.dp, vertical = 6.dp), style = MaterialTheme.typography.labelLarge,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
    }

@Composable
private fun DealPill(m: Meal) = deals(m)?.let { Pill(it, MaterialTheme.colorScheme.tertiaryContainer, MaterialTheme.colorScheme.onTertiaryContainer) }

@Composable
private fun FavoriteButton(r: Recipe, vm: MainViewModel) {
    val on = vm.saved.any { it.recipe.url == r.url && it.favorite }
    IconButton({ vm.toggleFavorite(r) }) {
        Icon(if (on) HeartFilled else HeartOutline, if (on) "Retirer des favoris" else "Ajouter aux favoris",
            tint = if (on) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Étoiles de 1 à 5; [onRate] null : affichage seul. */
@Composable
private fun Stars(rating: Int?, size: Int = 32, onRate: ((Int) -> Unit)? = null) = Row {
    (1..5).forEach { n ->
        val on = rating != null && n <= rating
        val star = @Composable { Icon(if (on) StarFilled else StarOutline, null, Modifier.size(size.dp),
            tint = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline) }
        if (onRate == null) star()
        else IconButton({ onRate(n) }, Modifier.semantics { contentDescription = "$n étoile${if (n > 1) "s" else ""}" }) { star() }
    }
}

private val dateFormat = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.CANADA_FRENCH)
private fun date(millis: Long) = Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()).format(dateFormat)

/** Carte blanche à bordure fine, la surface de base de la charte. */
@Composable
private fun PopoteCard(onClick: () -> Unit, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) = Card(
    onClick, modifier.fillMaxWidth(),
    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLowest),
    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant), content = content,
)

@Composable
private fun MyList(vm: MainViewModel) = Column(Modifier.fillMaxSize()) {
    Text("Mes recettes", style = MaterialTheme.typography.headlineMedium)
    Text("Elles sont proposées avant les recettes des sites quand elles correspondent.",
        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Spacer(Modifier.height(16.dp))
    Button({ vm.go(Screen.EditRecipe(null)) }, Modifier.fillMaxWidth()) { Text("Ajouter une recette") }
    if (vm.mine.isEmpty()) Text("Aucune recette pour l'instant.", Modifier.padding(top = 16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
    LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(vertical = 16.dp)) {
        items(vm.mine) { r ->
            PopoteCard({ vm.go(Screen.EditRecipe(r)) }) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(r.title, style = MaterialTheme.typography.titleMedium)
                    Text("${r.ingredients.size} ingrédients" + (r.servings?.let { " · $it portions" } ?: "") + (r.minutes?.let { " · $it min" } ?: ""),
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
private fun EditRecipe(recipe: Recipe?, vm: MainViewModel) {
    var title by rememberSaveable { mutableStateOf(recipe?.title ?: "") }
    var servings by rememberSaveable { mutableStateOf(recipe?.servings?.toString() ?: "4") }
    var minutes by rememberSaveable { mutableStateOf(recipe?.minutes?.toString() ?: "") }
    var ingredients by rememberSaveable { mutableStateOf(recipe?.ingredients?.joinToString("\n") ?: "") }
    var steps by rememberSaveable { mutableStateOf(recipe?.steps?.joinToString("\n") ?: "") }
    val lines = { text: String -> text.lines().map { it.trim() }.filter { it.isNotEmpty() } }
    val servingsN = servings.toIntOrNull()?.takeIf { it in 1..50 }
    val minutesOk = minutes.isBlank() || minutes.toIntOrNull()?.takeIf { it > 0 } != null
    val valid = title.isNotBlank() && lines(ingredients).isNotEmpty() && servingsN != null && minutesOk

    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(if (recipe == null) "Nouvelle recette" else "Modifier la recette", style = MaterialTheme.typography.headlineMedium)
        OutlinedTextField(title, { title = it }, Modifier.fillMaxWidth(), label = { Text("Nom") }, singleLine = true)
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedTextField(servings, { servings = it }, Modifier.weight(1f), label = { Text("Portions") }, isError = servingsN == null,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), singleLine = true)
            OutlinedTextField(minutes, { minutes = it }, Modifier.weight(1f), label = { Text("Temps total (min)") }, isError = !minutesOk,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), singleLine = true)
        }
        OutlinedTextField(ingredients, { ingredients = it }, Modifier.fillMaxWidth(), minLines = 4,
            label = { Text("Ingrédients, un par ligne (ex. : 500 g de boeuf haché)") })
        OutlinedTextField(steps, { steps = it }, Modifier.fillMaxWidth(), minLines = 4, label = { Text("Étapes, une par ligne") })
        Button(
            { vm.saveRecipe(Recipe(title.trim(), recipe?.url ?: "", servingsN, minutes.toIntOrNull(), lines(ingredients), lines(steps), null)) },
            Modifier.fillMaxWidth(), enabled = valid,
        ) { Text("Enregistrer") }
        if (recipe != null) OutlinedButton({ vm.deleteRecipe(recipe.url) }, Modifier.fillMaxWidth()) { Text("Supprimer") }
    }
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
private fun Form(week: Boolean, savedPostal: String, savedDiets: Set<Diet>, savedMissing: Set<Equipment>, onSubmit: (Preferences) -> Unit) {
    var people by rememberSaveable { mutableStateOf("2") }
    var budget by rememberSaveable { mutableStateOf(if (week) "150" else "20") }
    var diets by rememberSaveable { mutableStateOf(savedDiets) }
    var avoid by rememberSaveable { mutableStateOf("") }
    var wish by rememberSaveable { mutableStateOf("") }
    var maxMinutes by rememberSaveable { mutableStateOf<Int?>(null) }
    var course by rememberSaveable { mutableStateOf(Course.PLAT) }
    var equipment by rememberSaveable { mutableStateOf(Equipment.entries.toSet() - savedMissing) }
    var postal by rememberSaveable { mutableStateOf(savedPostal) }
    val peopleN = people.toIntOrNull()?.takeIf { it in 1..20 }
    val budgetN = budget.replace(',', '.').toDoubleOrNull()?.takeIf { it > 0 }
    val postalOk = postal.isBlank() || Regex("""[A-Za-z]\d[A-Za-z] ?\d[A-Za-z]\d""").matches(postal.trim())

    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(if (week) "La semaine" else "Un repas", style = MaterialTheme.typography.headlineMedium)
        OutlinedTextField(people, { people = it }, Modifier.fillMaxWidth(), label = { Text("Nombre de personnes") },
            isError = peopleN == null, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), singleLine = true)
        OutlinedTextField(budget, { budget = it }, Modifier.fillMaxWidth(),
            label = { Text(if (week) "Budget pour la semaine ($)" else "Budget pour le repas ($)") },
            isError = budgetN == null, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true)
        OutlinedTextField(postal, { postal = it }, Modifier.fillMaxWidth(), label = { Text("Code postal (prix des circulaires)") },
            isError = !postalOk, supportingText = { Text("Facultatif : sans code postal, les prix sont estimés.") }, singleLine = true)
        Text("Préférences alimentaires", style = MaterialTheme.typography.titleSmall)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Diet.entries.forEach { d ->
                FilterChip(d in diets, { diets = if (d in diets) diets - d else diets + d }, { Text(d.label) })
            }
        }
        Text("Matériel disponible", style = MaterialTheme.typography.titleSmall)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Equipment.entries.forEach { e ->
                FilterChip(e in equipment, { equipment = if (e in equipment) equipment - e else equipment + e }, { Text(e.label) })
            }
        }
        if (!week) {
            Text("Type de plat", style = MaterialTheme.typography.titleSmall)
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                Course.entries.forEachIndexed { i, k ->
                    SegmentedButton(course == k, { course = k }, SegmentedButtonDefaults.itemShape(i, Course.entries.size)) { Text(k.label) }
                }
            }
        }
        Text("Temps de préparation maximum", style = MaterialTheme.typography.titleSmall)
        Wheel(MINUTES, maxMinutes, { m -> m?.let { "$it min" } ?: "Peu importe" }) { maxMinutes = it }
        OutlinedTextField(avoid, { avoid = it }, Modifier.fillMaxWidth(), label = { Text("Ingrédients à éviter (séparés par des virgules)") })
        OutlinedTextField(wish, { wish = it }, Modifier.fillMaxWidth(), label = { Text("Une envie ? (ex. : poulet, mexicain)") }, singleLine = true)
        Button(
            { onSubmit(Preferences(peopleN!!, budgetN!!, diets, avoid.split(',').map { it.trim() }.filter { it.isNotEmpty() }, maxMinutes, wish, postal.trim(), course.takeUnless { week }, Equipment.entries.toSet() - equipment)) },
            Modifier.fillMaxWidth().heightIn(min = 52.dp), enabled = peopleN != null && budgetN != null && postalOk,
        ) { Text("Générer", style = MaterialTheme.typography.titleMedium) }
    }
}

/** Choix du temps max : de 10 min à 3 h, puis sans limite. */
private val MINUTES: List<Int?> = (10..180 step 5).toList() + null

/** Roulette verticale : la valeur au centre est choisie quand elle s'arrête; toucher une valeur la centre. */
@Composable
private fun <T> Wheel(values: List<T>, selected: T, label: (T) -> String, onSelect: (T) -> Unit) {
    val rowH = 44.dp
    val state = rememberLazyListState(values.indexOf(selected).coerceAtLeast(0))
    val scope = rememberCoroutineScope()
    val center by remember {
        derivedStateOf {
            val info = state.layoutInfo
            val mid = (info.viewportStartOffset + info.viewportEndOffset) / 2
            info.visibleItemsInfo.minByOrNull { abs(it.offset + it.size / 2 - mid) }?.index ?: state.firstVisibleItemIndex
        }
    }
    LaunchedEffect(state) {
        snapshotFlow { if (state.isScrollInProgress) null else center }.filterNotNull().collect { onSelect(values[it]) }
    }
    val c = MaterialTheme.colorScheme
    Box(Modifier.fillMaxWidth().height(rowH * 3), contentAlignment = Alignment.Center) {
        Box(Modifier.fillMaxWidth().height(rowH).background(c.primaryContainer, RoundedCornerShape(12.dp)))
        LazyColumn(Modifier.fillMaxSize(), state, PaddingValues(vertical = rowH), flingBehavior = rememberSnapFlingBehavior(state)) {
            items(values.size) { i ->
                Text(label(values[i]),
                    Modifier.fillMaxWidth().height(rowH).clickable { scope.launch { state.animateScrollToItem(i) } }.wrapContentHeight(),
                    style = if (i == center) MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodyLarge,
                    color = if (i == center) c.onPrimaryContainer else c.onSurfaceVariant,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            }
        }
    }
}

@Composable
private fun WeekPlan(s: Screen.Week, vm: MainViewModel) = Column(Modifier.fillMaxSize()) {
    val total = s.meals.sumOf { it.cost }
    Text("Votre semaine", style = MaterialTheme.typography.headlineMedium)
    Text("Total estimé : ${total.money()} / budget ${s.prefs.budget.money()}",
        color = if (total > s.prefs.budget) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
    s.meals.firstOrNull()?.store?.takeIf { it.isNotEmpty() }?.let {
        Text("Tout chez $it, l'épicerie la moins chère cette semaine", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
    }
    if (s.meals.size < 14) Text("${14 - s.meals.size} repas n'ont pas pu être trouvés.", color = MaterialTheme.colorScheme.error)
    Spacer(Modifier.height(8.dp))
    Button({ vm.go(Screen.Shopping(s.meals)) }, Modifier.fillMaxWidth().heightIn(min = 52.dp)) { Text("Liste d'épicerie", style = MaterialTheme.typography.titleMedium) }
    LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(vertical = 16.dp)) {
        itemsIndexed(s.meals) { i, m ->
            PopoteCard({ vm.go(Screen.Detail(m)) }) {
              Box(Modifier.fillMaxWidth()) {
                // Photo en haut à droite, fondue vers la gauche et vers le bas dans le fond de la carte.
                RemoteImage(m.recipe.image, m.recipe.title, Modifier.align(Alignment.TopEnd).width(150.dp).height(110.dp)
                    .graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
                    .drawWithContent {
                        drawContent()
                        drawRect(Brush.horizontalGradient(0f to Color.Transparent, 0.6f to Color.Black), blendMode = BlendMode.DstIn)
                        drawRect(Brush.verticalGradient(0.4f to Color.Black, 1f to Color.Transparent), blendMode = BlendMode.DstIn)
                    })
                Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(m.label.uppercase(), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(m.recipe.title, style = MaterialTheme.typography.titleMedium)
                        nutrition(m)?.let { Text(it, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                        DealPill(m)
                        if (vm.replacing == i) Row(Modifier.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                            Text("Recherche d'un autre repas…", style = MaterialTheme.typography.labelLarge)
                        }
                        else OutlinedButton({ vm.replaceMeal(s, i) }, Modifier.heightIn(min = 48.dp), enabled = vm.replacing == null) { Text("Remplacer") }
                    }
                    // Fonds opaques : prix et cœur restent lisibles par-dessus la photo.
                    Pill(m.cost.money(), MaterialTheme.colorScheme.primaryContainer, MaterialTheme.colorScheme.onPrimaryContainer)
                    Surface(shape = CircleShape, color = MaterialTheme.colorScheme.surfaceContainerLowest.copy(alpha = 0.85f)) { FavoriteButton(m.recipe, vm) }
                }
              }
            }
        }
    }
}

@Composable
private fun Options(s: Screen.Options, vm: MainViewModel) = Column(Modifier.fillMaxSize()) {
    Text("5 idées pour ce soir", style = MaterialTheme.typography.headlineMedium)
    Text("Budget ${s.prefs.budget.money()} · ${s.prefs.people} personne(s)", color = MaterialTheme.colorScheme.onSurfaceVariant)
    Spacer(Modifier.height(12.dp))
    OutlinedButton({ vm.back(); vm.generate(s.prefs, false, s.seen) }, Modifier.fillMaxWidth().heightIn(min = 48.dp),
        border = BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary)) { Text("5 autres idées") }
    LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp), contentPadding = PaddingValues(vertical = 8.dp)) {
        items(s.meals) { m ->
            PopoteCard({ vm.go(Screen.Detail(m)) }) {
                RemoteImage(m.recipe.image, m.recipe.title, Modifier.fillMaxWidth().height(160.dp))
                Column(Modifier.padding(start = 14.dp, end = 4.dp, top = 4.dp, bottom = 14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(m.recipe.title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                        FavoriteButton(m.recipe, vm)
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(listOfNotNull(m.recipe.minutes?.let { "$it min" }, m.cost.money(), m.store.takeIf { it.isNotEmpty() }?.let { "chez $it" }, host(m.recipe.url)).joinToString(" · "),
                            Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        DealPill(m)
                    }
                    nutrition(m)?.let { Text(it, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary) }
                }
            }
        }
    }
}

// shortcut: cache en mémoire seulement (perdu à la fermeture de l'app); passer à Coil s'il faut un cache sur disque.
private val images = LruCache<String, ImageBitmap>(60)

@Composable
private fun RemoteImage(url: String?, description: String, modifier: Modifier) {
    val image by produceState(url?.let(images::get), url) {
        if (value == null) value = url?.let {
            withContext(Dispatchers.IO) { runCatching { URL(it).openStream().use(BitmapFactory::decodeStream)?.asImageBitmap() }.getOrNull() }
                ?.also { bitmap -> images.put(it, bitmap) }
        }
    }
    image?.let { Image(it, description, modifier, contentScale = ContentScale.Crop) }
}

@Composable
private fun MealDetail(m: Meal, vm: MainViewModel) {
    val uri = LocalUriHandler.current
    val items = remember(m) { m.ingredients.map { ShoppingList.item(m, it) } }
    val inList = vm.groceries.map { it.key }.toSet()
    LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        item {
            RemoteImage(m.recipe.image, m.recipe.title, Modifier.fillMaxWidth().height(220.dp))
            Row(Modifier.padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(m.recipe.title, Modifier.weight(1f), style = MaterialTheme.typography.headlineMedium)
                FavoriteButton(m.recipe, vm)
            }
            Row(Modifier.padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                m.recipe.minutes?.let { Pill("$it min", MaterialTheme.colorScheme.surfaceContainerLowest, MaterialTheme.colorScheme.onSurface) }
                Pill(m.cost.money(), MaterialTheme.colorScheme.primaryContainer, MaterialTheme.colorScheme.onPrimaryContainer)
                if (m.store.isNotEmpty()) Pill("chez ${m.store}", MaterialTheme.colorScheme.surfaceContainerLowest, MaterialTheme.colorScheme.onSurface)
                DealPill(m)
            }
            m.nutrition?.let { n ->
                Row(Modifier.padding(bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Pill("${n.kcal} kcal", MaterialTheme.colorScheme.surfaceContainerLowest, MaterialTheme.colorScheme.onSurface)
                    Pill("${n.protein} g protéines", MaterialTheme.colorScheme.surfaceContainerLowest, MaterialTheme.colorScheme.onSurface)
                    Text(if (n.source != null) "par portion, selon ${n.source}" else "par portion, estimé",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            val entry = vm.saved.firstOrNull { it.recipe.url == m.recipe.url }
            val chosenAt = entry?.chosenAt
            if (chosenAt == null) {
                Button({ vm.choose(m.recipe) }, Modifier.fillMaxWidth().heightIn(min = 52.dp)) {
                    Text("Je choisis cette recette", style = MaterialTheme.typography.titleMedium)
                }
            } else {
                Text("Choisie le ${date(chosenAt)} · ta note :", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
                Stars(entry?.rating) { vm.rate(m.recipe, it) }
            }
            if (!MyRecipes.isMine(m.recipe.url)) TextButton({ uri.openUri(m.recipe.url) }) { Text("Voir la recette sur ${host(m.recipe.url)}") }
            if (m.ingredients.any { it.product?.estimated == true })
                Text("* prix estimé : produit absent de la circulaire ${m.store.ifEmpty { "de la semaine" }}",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(Modifier.fillMaxWidth().padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("INGRÉDIENTS", Modifier.weight(1f), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                // Le garde-manger n'est pas ajouté d'office : on en a déjà, sauf exception cochée à la main.
                val toAdd = items.filterIndexed { i, it -> !m.ingredients[i].pantry && it.key !in inList }
                TextButton({ vm.addGroceries(toAdd) }, enabled = toAdd.isNotEmpty()) { Text("Tout ajouter à ma liste") }
            }
        }
        items(m.ingredients.indices.toList()) { i ->
            val ing = m.ingredients[i]
            val p = ing.product
            val deal = p != null && !p.estimated
            val checked = items[i].key in inList
            Row(
                Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    .toggleable(checked, role = Role.Checkbox) { vm.toggleGrocery(items[i]) }.padding(vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically,
            ) {
                Checkbox(checked, onCheckedChange = null)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(Ingredients.scale(ing.line, m.scale), style = MaterialTheme.typography.bodyLarge)
                    Text(when {
                        ing.pantry -> "Garde-manger"
                        deal -> "En circulaire · ${p!!.name}"
                        p != null -> "Prix estimé"
                        else -> ""
                    }, style = MaterialTheme.typography.labelMedium,
                        color = if (deal) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Text(when {
                    ing.pantry || p == null -> "–"
                    else -> (ing.cost * m.scale).money() + if (p.estimated) "*" else "" // part utilisée : les lignes font le total
                }, style = MaterialTheme.typography.titleSmall,
                    color = if (deal) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurface)
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        }
        item {
            Text("PRÉPARATION", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 16.dp))
        }
        items(m.recipe.steps.withIndex().toList()) { (i, step) ->
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("${i + 1}", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
                Text(step, style = MaterialTheme.typography.bodyLarge)
            }
        }
    }
}

@Composable
private fun Journal(vm: MainViewModel) = Column(Modifier.fillMaxSize()) {
    val c = MaterialTheme.colorScheme
    var favoritesOnly by rememberSaveable { mutableStateOf(false) }
    Text("Favoris et recettes choisies", style = MaterialTheme.typography.headlineMedium)
    Text("Les recettes notées 4 ou 5 étoiles et les favoris sont proposés en priorité; celles à 1 ou 2 étoiles ne reviennent plus.",
        style = MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant)
    Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(!favoritesOnly, { favoritesOnly = false }, { Text("Toutes") })
        FilterChip(favoritesOnly, { favoritesOnly = true }, { Text("Favoris") })
    }
    val list = vm.saved.filter { !favoritesOnly || it.favorite }.sortedByDescending { it.chosenAt ?: 0 }
    if (list.isEmpty()) Text(if (favoritesOnly) "Aucun favori. Touche le cœur à côté d'une recette pour l'ajouter."
        else "Rien pour l'instant. Choisis une recette ou touche son cœur pour la retrouver ici.",
        Modifier.padding(top = 16.dp), color = c.onSurfaceVariant)
    LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(vertical = 16.dp)) {
        items(list, key = { it.recipe.url }) { e ->
            PopoteCard({ vm.openSaved(e.recipe) }) {
                Row(Modifier.padding(start = 16.dp, end = 4.dp, top = 8.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(e.recipe.title, style = MaterialTheme.typography.titleMedium)
                        Text(listOfNotNull(host(e.recipe.url), e.chosenAt?.let { "choisie le ${date(it)}" }).joinToString(" · "),
                            style = MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant)
                        if (e.rating != null) Stars(e.rating, size = 18)
                    }
                    FavoriteButton(e.recipe, vm)
                }
            }
        }
    }
}

@Composable
private fun Groceries(vm: MainViewModel) = Column(Modifier.fillMaxSize()) {
    val c = MaterialTheme.colorScheme
    var confirmClear by remember { mutableStateOf(false) }
    Text("Ma liste de courses", style = MaterialTheme.typography.headlineMedium)
    if (vm.groceries.isEmpty()) {
        Text("Ta liste est vide. Coche des ingrédients dans le détail d'une recette pour les ajouter.",
            Modifier.padding(top = 12.dp), color = c.onSurfaceVariant)
        return@Column
    }
    Text("Reste à acheter : environ ${vm.groceriesCost().money()}", style = MaterialTheme.typography.titleSmall, color = c.primary)
    LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(vertical = 8.dp)) {
        // Groupé par recette; ce qui est déjà acheté descend en bas de chaque groupe.
        vm.groceries.groupBy { it.recipe }.forEach { (recipe, list) ->
            item(key = "r:$recipe") {
                Text(recipe.uppercase(), Modifier.padding(top = 16.dp, bottom = 4.dp), style = MaterialTheme.typography.labelLarge, color = c.onSurfaceVariant)
            }
            items(list.sortedBy { it.bought }, key = { it.key }) { g ->
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 48.dp)
                        .toggleable(g.bought, role = Role.Checkbox) { vm.setBought(g, it) }.padding(vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(g.bought, onCheckedChange = null)
                    Column(Modifier.weight(1f)) {
                        Text(g.text, style = MaterialTheme.typography.bodyLarge,
                            textDecoration = if (g.bought) TextDecoration.LineThrough else null,
                            color = if (g.bought) c.onSurfaceVariant else c.onSurface)
                        g.product?.let { Text(if (g.deal) "En circulaire · $it" else it, style = MaterialTheme.typography.labelMedium,
                            color = if (g.deal && !g.bought) c.tertiary else c.onSurfaceVariant) }
                    }
                    g.price?.let { Text(it.money() + if (g.deal) "" else "*", style = MaterialTheme.typography.titleSmall,
                        color = if (g.deal && !g.bought) c.tertiary else c.onSurfaceVariant) }
                }
            }
        }
    }
    Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        OutlinedButton({ vm.removeBought() }, Modifier.weight(1f).heightIn(min = 48.dp), enabled = vm.groceries.any { it.bought }) { Text("Retirer les achetés") }
        TextButton({ confirmClear = true }, Modifier.heightIn(min = 48.dp)) { Text("Vider") }
    }
    if (confirmClear) AlertDialog(
        onDismissRequest = { confirmClear = false },
        title = { Text("Vider la liste ?") },
        text = { Text("Tous les ingrédients de la liste seront retirés.") },
        confirmButton = { TextButton({ vm.clearGroceries(); confirmClear = false }) { Text("Vider") } },
        dismissButton = { TextButton({ confirmClear = false }) { Text("Annuler") } },
    )
}

@Composable
private fun Shopping(meals: List<Meal>) {
    val list = remember(meals) { Planner.shoppingList(meals) }
    Text("Liste d'épicerie", style = MaterialTheme.typography.headlineMedium)
    Text("À l'achat${meals.firstOrNull()?.store?.takeIf { it.isNotEmpty() }?.let { " chez $it" } ?: ""} (un emballage par produit) : ${list.sumOf { it.first.price }.money()}",
        style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
    LazyColumn(contentPadding = PaddingValues(vertical = 8.dp)) {
        items(list) { (p, lines) ->
            ListItem(
                headlineContent = { Text(p.name + if (p.estimated) " *" else "", style = MaterialTheme.typography.titleSmall) },
                supportingContent = { Text(lines.joinToString("\n"), color = MaterialTheme.colorScheme.onSurfaceVariant) },
                trailingContent = {
                    Text(p.price.money(), style = MaterialTheme.typography.titleSmall,
                        color = if (p.estimated) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.tertiary)
                },
                colors = ListItemDefaults.colors(containerColor = Color.Transparent),
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        }
    }
}

/** « ≈ 650 kcal · 42 g protéines / portion »; « ≈ » seulement quand c'est l'app qui estime. */
private fun nutrition(m: Meal) = m.nutrition?.let { n -> "${if (n.source == null) "≈ " else ""}${n.kcal} kcal · ${n.protein} g protéines / portion" }

private fun deals(m: Meal) = m.deals.takeIf { it > 0 }?.let { "$it en rabais" }

private fun host(url: String) = if (MyRecipes.isMine(url)) "Mes recettes" else runCatching { java.net.URI(url).host.removePrefix("www.") }.getOrDefault(url)
