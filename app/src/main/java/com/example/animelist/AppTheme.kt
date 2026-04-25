package com.example.animelist

/** Soft Palette Collection — muted, pastel-friendly themes */
enum class AppTheme(
    val id: String,
    val labelPl: String,
    val emoji: String,
    val primaryHex: String,
    val primaryDimHex: String,
    val secondaryHex: String,
    val tertiaryHex: String,
    val styleRes: Int
) {
    NEON_PURPLE("neon_purple", "Soft Lavender",  "🪻", "#C4A7E7", "#7F5CB8", "#91D7E3", "#F4A261", R.style.Theme_AnimeApp_NeonPurple),
    DRACULA(    "dracula",     "Catppuccin",     "🐱", "#CBA6F7", "#8B5CF6", "#89B4FA", "#FAB387", R.style.Theme_AnimeApp_Dracula),
    NORD(       "nord",        "Nord Soft",      "🧊", "#8FBCBB", "#5E81AC", "#88C0D0", "#EBCB8B", R.style.Theme_AnimeApp_Nord),
    METROPOLIS( "metropolis",  "Sage Meadow",    "🌿", "#A8C5A0", "#4A7A55", "#7CC5B8", "#D4A96A", R.style.Theme_AnimeApp_Metropolis),
    LASER(      "laser",       "Cherry Blossom", "🌸", "#E8A0B4", "#A84E72", "#C8A8D4", "#F0D4A8", R.style.Theme_AnimeApp_Laser),
    AURORA(     "aurora",      "Autumn Ember",   "🍂", "#E8A47A", "#A85830", "#D4845A", "#F0D4A0", R.style.Theme_AnimeApp_Aurora),
    BUSHIDO(    "bushido",     "Mint Dusk",      "🌊", "#7ECACA", "#348888", "#98D4C0", "#F0A878", R.style.Theme_AnimeApp_Bushido),
    VAPORWAVE(  "vaporwave",   "Moonstone",      "🌙", "#9BBAD4", "#4E7A9E", "#A4C8A4", "#D4C0A0", R.style.Theme_AnimeApp_Vaporwave),
    GOLD(       "gold",        "Rose Dust",      "🌷", "#D4A0B8", "#905878", "#B8A0C4", "#F0D4C4", R.style.Theme_AnimeApp_Gold),
    SERIKA(     "serika",      "Golden Hour",    "🌅", "#D4B86A", "#9E7A28", "#C4906A", "#F0D8A4", R.style.Theme_AnimeApp_Serika),
    NAICA(      "naica",       "Naica Crystal",  "💎", "#C4A7E7", "#7F5CB8", "#91D7E3", "#F4A261", R.style.Theme_AnimeApp_Naica),
    ABYSS(      "abyss",       "Abyss",          "🌀", "#00D4FF", "#0099BB", "#7B68EE", "#00FFB3", R.style.Theme_AnimeApp_Abyss),
    SYNTHWAVE(  "synthwave",   "Synthwave",      "🕹️", "#FF0080", "#BB0060", "#BF00FF", "#FFE600", R.style.Theme_AnimeApp_Synthwave),
    TOKYO_NIGHT("tokyo_night", "Tokyo Night",    "🗼", "#7AA2F7", "#3D59A1", "#BB9AF7", "#E0AF68", R.style.Theme_AnimeApp_TokyoNight),
    CRIMSON(    "crimson",     "Crimson",        "🔴", "#FF4444", "#BB2222", "#FF8C69", "#FFD700", R.style.Theme_AnimeApp_Crimson),
    JADE(       "jade",        "Jade",           "🪨", "#00D4A0", "#009970", "#50E3C2", "#F5A623", R.style.Theme_AnimeApp_Jade),
;
    companion object {
        val DEFAULT = NEON_PURPLE
        fun fromId(id: String?) = values().find { it.id == id } ?: DEFAULT
    }
}
