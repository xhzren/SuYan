package cn.lumina.plugins

/** Composition root. The app knows this catalog, never the individual plugins. */
fun builtIns() = listOf(sceneRecipes(), viewingShortcuts(), tinyAsr(), subtitleTranslation())
