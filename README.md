# Popote

Application Android de planification de repas.

- **Repas unique** : 5 idées de repas au choix, avec photo, dans le budget du repas.
- **Ma liste de courses** : dans le détail d'une recette, on coche les ingrédients à acheter; la liste
  les regroupe par recette, et on coche ce qui est acheté pendant l'épicerie.
- **Favoris et notes** : un cœur met une recette en favori; « Je choisis cette recette » la retient, et on
  lui donne 1 à 5 étoiles. Les recettes à 4-5 étoiles et les favoris sont proposés en priorité (et leurs
  aliments principaux cherchés plus souvent); celles à 1-2 étoiles ne sont plus proposées.
- **Mes recettes** : l'utilisateur enregistre ses propres recettes; elles passent avant celles des sites
  quand elles correspondent à la recherche. Elles restent sur le téléphone (`mes-recettes.json`).
- **Semaine** : 14 repas (midi et soir, du lundi au dimanche) et une liste d'épicerie.

L'app pose quelques questions : nombre de personnes, budget, préférences alimentaires
(végétarien, végane, pescétarien, sans porc, sans gluten, sans lactose, sans noix),
temps maximum, ingrédients à éviter et une envie facultative.

## Fonctionnement

- **Recettes** : recherche sur Ricardo (via son API de recherche) et Marmiton, puis lecture du bloc
  schema.org `Recipe` (JSON-LD) de la page. Chaque recette affiche un lien vers sa source.
- **Rabais d'abord** : les aliments principaux en circulaire (poulet, saumon, champignons…) sont cherchés
  avant les thèmes habituels, et entre deux recettes dans le budget, celle qui a le plus d'ingrédients en
  rabais gagne.
- **Prix** : les circulaires de la semaine de Super C, Maxi, IGA, Metro, Walmart et Provigo pour le code postal
  donné, lues via Flipp (superc.ca bloque les programmes). Un repas est acheté dans une seule épicerie, celle où
  il coûte le moins; en mode semaine, toute la semaine dans la même. Si l'ingrédient n'est pas dans la
  circulaire, ou sans code postal, un prix moyen estimé est affiché avec un `*`.
  Le sel, le poivre, l'huile et l'eau comptent comme garde-manger et ne sont pas facturés.
- **Calories et protéines** : par portion, celles publiées par le site quand il y en a (Marmiton), sinon
  estimées à partir des ingrédients (quantités converties en grammes × table d'aliments courants, `Nutrition.kt`).
  Pas d'estimation si moins de 60 % des ingrédients sont reconnus.
- **Coût d'un repas** : prix des produits × (personnes / portions de la recette).
- Les quantités des ingrédients sont ajustées au nombre de personnes.

## Charte graphique

Direction « Marché frais » : fond crème `#FBF7F0`, vert basilic `#2F6B4F` pour l'action, rouge tomate
réservé aux rabais, police Plus Jakarta Sans (licence OFL, `licenses/`). Mode clair et sombre selon le
téléphone. Couleurs, typo et formes : `app/src/main/java/com/foodcreator/app/Theme.kt`.

## Structure

- `core/` : logique en Kotlin pur (recettes, prix des circulaires, filtres alimentaires, planification), avec tests.
- `app/` : interface Android (Jetpack Compose).

## Compiler

```
./gradlew :core:test :app:assembleDebug
```

L'APK se trouve dans `app/build/outputs/apk/debug/`. GitHub Actions le compile à chaque push
et le publie en Release :
[télécharger la dernière version](https://github.com/MapleCialys/Food-creator/releases/latest/download/FoodCreator.apk).

## Limites connues

- Les adresses de recherche des sites de recettes sont dans `core/src/main/kotlin/com/foodcreator/core/Recipes.kt`.
- Les prix viennent d'une API Flipp publique mais non documentée (`Flipp.kt`) : elle peut changer sans préavis.
  Seuls les produits en circulaire ont un vrai prix (quelques centaines par semaine); un prix au lb est pris tel quel.
- Le filtre alimentaire repose sur des mots-clés : en cas d'allergie grave, relisez la recette.
