package com.tts

import android.speech.tts.TextToSpeech
import android.speech.tts.Voice

/** The voice an utterance is spoken with. */
sealed interface VoiceChoice {
    data object Default : VoiceChoice
    data class ById(val id: String) : VoiceChoice

    /** Whichever voice the user prefers for that language. */
    data class ByLanguage(val tag: String) : VoiceChoice
}

/** [warning] is set when [voice] is not the one that was asked for. */
data class Selection(val voice: VoiceChoice, val warning: String? = null)

/**
 * One installed voice, decoupled from [android.speech.tts.Voice] so the selection and
 * filtering rules can be exercised without the Android framework.
 */
data class VoiceInfo(
    val id: String,
    val languageTag: String,
    val displayLanguage: String,
    val displayCountry: String,
    val requiresNetwork: Boolean,
    val features: Set<String> = emptySet(),
) {
    /**
     * Whether this voice can actually speak on this device.
     *
     * Network voices always can. Local ones are excluded when the engine flags them as not
     * installed, or when they are Google TTS "-language" routing stubs — those report as
     * local and high quality, but `speak()` fails silently with no callbacks when the pack is
     * not downloaded.
     */
    fun isUsable(): Boolean = when {
        requiresNetwork -> true
        features.contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED) -> false
        id.endsWith("-language") -> false
        else -> true
    }

    /**
     * A readable label, since Android exposes no human name for a voice.
     */
    fun displayName(): String =
        listOfNotNull(localeLabel(), variantLabel(), connectionLabel()).joinToString(" · ")

    private fun localeLabel(): String =
        if (displayCountry.isEmpty()) displayLanguage else "$displayLanguage ($displayCountry)"

    private fun connectionLabel(): String = if (requiresNetwork) "Network" else "Local"

    /**
     * Whatever is left of the ID once the locale and the connection suffix are removed —
     * the variant and gender that actually tell two voices of the same locale apart.
     */
    private fun variantLabel(): String? =
        id.removeSuffixIgnoringCase("-local")
            .removeSuffixIgnoringCase("-network")
            .removePrefixIgnoringCase(languageTag)
            .removePrefix("-")
            .removePrefixIgnoringCase("x-")
            .replace('#', ' ')
            .replace('_', ' ')
            .split(" ")
            .filter { it.isNotBlank() }
            .joinToString(" ") { word ->
                // Only all-lowercase words are capitalized, so engine acronyms such as
                // "SMTf00" survive intact.
                if (word == word.lowercase()) word.replaceFirstChar(Char::uppercaseChar) else word
            }
            .ifBlank { null }

    companion object {
        fun from(voice: Voice): VoiceInfo = VoiceInfo(
            id = voice.name,
            languageTag = voice.locale.toLanguageTag(),
            displayLanguage = voice.locale.displayLanguage,
            displayCountry = voice.locale.displayCountry,
            requiresNetwork = voice.isNetworkConnectionRequired,
            features = voice.features.orEmpty(),
        )
    }
}

private fun String.removePrefixIgnoringCase(prefix: String): String =
    if (startsWith(prefix, ignoreCase = true)) substring(prefix.length) else this

private fun String.removeSuffixIgnoringCase(suffix: String): String =
    if (endsWith(suffix, ignoreCase = true)) dropLast(suffix.length) else this

/** Selection, filtering and ordering of installed voices. */
object VoiceCatalog {

    /**
     * Whether [filter] names [languageTag] or one of its parents: both "pt" and "pt-BR" match
     * a "pt-BR" voice, while "US" does not match "en-US" and "fi" does not match "fil-PH".
     */
    fun languageMatches(languageTag: String, filter: String): Boolean =
        "${normalized(languageTag)}-".startsWith("${normalized(filter)}-")

    private fun normalized(tag: String): String = tag.lowercase().replace('_', '-')

    /**
     * The voices to show for [filter]: usable ones only, local before network, deduplicated
     * by ID and ordered so the list is stable between calls.
     */
    fun listable(voices: Collection<VoiceInfo>, filter: String?): List<VoiceInfo> =
        voices
            .filter { it.isUsable() }
            .filter { filter == null || languageMatches(it.languageTag, filter) }
            .sortedWith(
                compareBy(
                    { if (it.requiresNetwork) 1 else 0 },
                    { it.languageTag },
                    { it.id },
                )
            )
            .distinctBy { it.id }

    /** The voice a request asks for: an explicit ID wins over a language. */
    fun choose(voices: Collection<VoiceInfo>, voiceId: String?, language: String?): Selection {
        if (voiceId == null) {
            return Selection(language?.let(VoiceChoice::ByLanguage) ?: VoiceChoice.Default)
        }

        val usable = voices.filter { it.isUsable() }
        if (usable.any { it.id == voiceId }) return Selection(VoiceChoice.ById(voiceId))

        val substitute = substituteFor(usable, language ?: languageOf(voiceId))
            ?: return Selection(
                VoiceChoice.Default,
                "Voice '$voiceId' not found, using the default voice",
            )
        return Selection(
            VoiceChoice.ById(substitute.id),
            "Voice '$voiceId' not found, using '${substitute.id}' instead",
        )
    }

    private fun substituteFor(voices: Collection<VoiceInfo>, language: String): VoiceInfo? =
        voices.firstOrNull { !it.requiresNetwork && languageMatches(it.languageTag, language) }

    /** Android's voice IDs start with their locale: `pt-br-x-afs-local`. */
    private fun languageOf(voiceId: String): String =
        voiceId.split("-").take(2).joinToString("-")
}
