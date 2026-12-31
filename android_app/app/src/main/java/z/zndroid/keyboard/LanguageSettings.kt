package z.zndroid.keyboard

/** Favourite languages and which of them the keyboard opens with. */
data class LanguageSettings(
    val favourites: Set<Language> = Language.entries.toSet(),
    val default: Language = Language.English,
) {
    init {
        require(default in favourites)
    }

    /** The favourites, default first. The keyboard opens with the first one. */
    val cycle: List<Language>
        get() {
            val ordered = favourites.sorted()
            val start = ordered.indexOf(default)
            return ordered.drop(start) + ordered.take(start)
        }

    /** The last favourite cannot be removed. */
    fun withFavourite(language: Language, on: Boolean): LanguageSettings {
        val new = if (on) favourites + language else favourites - language
        if (new.isEmpty()) return this
        return LanguageSettings(new, if (default in new) default else new.min())
    }

    fun withDefault(language: Language) = LanguageSettings(favourites + language, language)
}

private const val KEY_FAVOURITES = "keyboard_languages"
private const val KEY_DEFAULT = "keyboard_default_language"

/**
 * Reads the keyboard's favourite languages and default from key_value_storage.
 * Missing or unreadable keys mean the defaults: every language, English first.
 */
suspend fun loadKeyboardLanguageSettings(): LanguageSettings {
    val storedFavourites = z.zndroid.sync.owner_of_interacting_with_server.readKeyValue(KEY_FAVOURITES)
    val storedDefault = z.zndroid.sync.owner_of_interacting_with_server.readKeyValue(KEY_DEFAULT)
    val favourites = storedFavourites
        ?.split(",")
        ?.mapNotNull { code -> Language.entries.firstOrNull { it.code == code.trim() } }
        ?.toSet()
        ?.takeIf { it.isNotEmpty() }
        ?: Language.entries.toSet()
    val default = Language.entries.firstOrNull { it.code == storedDefault?.trim() }
        ?.takeIf { it in favourites }
        ?: favourites.sorted().first()
    return LanguageSettings(favourites, default)
}

/** Persists the keyboard's favourite languages and default. */
suspend fun saveKeyboardLanguageSettings(settings: LanguageSettings) {
    z.zndroid.sync.owner_of_interacting_with_server.writeKeyValue(
        KEY_FAVOURITES,
        settings.favourites.sorted().joinToString(",") { it.code },
    )
    z.zndroid.sync.owner_of_interacting_with_server.writeKeyValue(KEY_DEFAULT, settings.default.code)
}
