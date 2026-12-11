# Popote

App Android (Kotlin, Compose) de planification de repas. Logique dans `core/` (JVM pur), écrans dans `app/`.

- Pas de JDK ni de SDK Android sur le poste : on ne compile pas en local. Pousser, puis suivre la CI avec `gh run watch` (`./gradlew :core:test :app:assembleDebug`).
- GitHub uniquement avec `gh`, pas de MCP GitHub.
- Ne jamais modifier `app/debug.keystore` : sa signature permet aux mises à jour de s'installer par-dessus l'app (un hook le bloque).
- Les sources web cassent sans prévenir : Flipp (`Flipp.kt`, 6 épiceries), Ricardo et Marmiton (`Recipes.kt`).
- Réponses, commentaires et commits en français.
