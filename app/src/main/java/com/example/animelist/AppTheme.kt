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
    NEON_PURPLE("neon_purple", "Ciepły Kamień",    "🪨", "#BFA070", "#7A6244", "#8AB5A2", "#AA9CBB", R.style.Theme_AnimeApp_NeonPurple),
    DRACULA(    "dracula",     "Zimna Stal",      "🔷", "#88A8C8", "#506A88", "#7ABCAC", "#A8A8C4", R.style.Theme_AnimeApp_Dracula),
    NORD(       "nord",        "Lodowy Mróz",     "🧊", "#80B8CC", "#487888", "#90B090", "#A4A8BC", R.style.Theme_AnimeApp_Nord),
    METROPOLIS( "metropolis",  "Zielona Łąka",    "🌿", "#A8B870", "#687840", "#C8A458", "#88B4A4", R.style.Theme_AnimeApp_Metropolis),
    LASER(      "laser",       "Ametyst",         "🔮", "#9C88C4", "#605080", "#88B4BC", "#C4A0B0", R.style.Theme_AnimeApp_Laser),
    AURORA(     "aurora",      "Morska Mgła",     "🌊", "#70BCA8", "#3E7864", "#8898BC", "#A8C4B0", R.style.Theme_AnimeApp_Aurora),
    BUSHIDO(    "bushido",     "Rdzawa Ziemia",   "🌑", "#B87A70", "#784840", "#A89060", "#C4A8A8", R.style.Theme_AnimeApp_Bushido),
    VAPORWAVE(  "vaporwave",   "Różany Zmierzch", "🌸", "#C490A8", "#80586C", "#9090C4", "#C4B090", R.style.Theme_AnimeApp_Vaporwave),
    GOLD(       "gold",        "Spalone Złoto",   "✨", "#C8A040", "#846420", "#B06860", "#D0C090", R.style.Theme_AnimeApp_Gold),
    SERIKA(     "serika",      "Złota Godzina",   "🌅", "#D4C888", "#887E48", "#A8B4BC", "#D0C0A8", R.style.Theme_AnimeApp_Serika),
    NAICA(      "naica",       "Kryształ",        "💜", "#A890C0", "#6A587C", "#88B0A8", "#C0B0D4", R.style.Theme_AnimeApp_Naica),
    ABYSS(      "abyss",       "Otchłań",         "🌀", "#00D4FF", "#0099BB", "#7B68EE", "#00FFB3", R.style.Theme_AnimeApp_Abyss),
    SYNTHWAVE(  "synthwave",   "Synthwave",       "🕹️", "#FF0080", "#BB0060", "#BF00FF", "#FFE600", R.style.Theme_AnimeApp_Synthwave),
    TOKYO_NIGHT("tokyo_night", "Tokio Nocą",     "🗼", "#7AA2F7", "#3D59A1", "#BB9AF7", "#E0AF68", R.style.Theme_AnimeApp_TokyoNight),
    CRIMSON(    "crimson",     "Karmazyn",        "🔴", "#FF4444", "#BB2222", "#FF8C69", "#FFD700", R.style.Theme_AnimeApp_Crimson),
    JADE(       "jade",        "Jadeit",          "💚", "#00D4A0", "#009970", "#50E3C2", "#F5A623", R.style.Theme_AnimeApp_Jade),
    SAKURA(     "sakura",      "Sakura",          "🌸", "#ffb7c5", "#e8829a", "#C8A8D8", "#D4B898", R.style.Theme_AnimeApp_Sakura),
    TEAL_STONE( "teal_stone",  "Morski Kamień",   "🌊", "#7dd4de", "#4a9aa8", "#8AB5A2", "#AA9CBB", R.style.Theme_AnimeApp_TealStone),
;
    companion object {
        val DEFAULT = NEON_PURPLE
        fun fromId(id: String?) = entries.find { it.id == id } ?: DEFAULT
    }
}
