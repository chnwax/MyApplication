package com.example.animelist

/** Personal 1–10 enjoyment ratings supplied by the user for the three completed tier lists. */
object PersonalRatings {
    data class Entry(
        val listType: ListType,
        val title: String,
        val rating: Int,
    )

    private val RAW = """
        GENERAL|Attack on titan|10
        GENERAL|Monster|10
        GENERAL|Hunter x Hunter|10
        GENERAL|Violet Evergarden|10
        GENERAL|Fullmetal alchemist brotherhood|10
        GENERAL|Mushoku Tensei|10
        GENERAL|Oshi No Ko|10
        GENERAL|Eighty six|10
        GENERAL|Erased|10
        GENERAL|Psycho-pass|9
        GENERAL|TOKYO GHOUL|9
        GENERAL|Darling in the Franxx|10
        GENERAL|Vinland Saga|9
        GENERAL|Terror in resonance|10
        GENERAL|Summer Time Rendering|10
        GENERAL|Made in Abyss|9
        GENERAL|Fire Force|10
        GENERAL|Code Geass|9
        GENERAL|Parasyte: The Maxim|10
        GENERAL|Steins;Gate|8
        GENERAL|Demon slayer|10
        GENERAL|Cyberpunk edgerunners|10
        GENERAL|Witch Hat Atelier|10
        GENERAL|Sentenced to be a hero|10
        GENERAL|dororo|10
        GENERAL|Chainsaw man|10
        GENERAL|Classroom of the Elite|10
        GENERAL|Moriarty the Patriot|9
        GENERAL|Darker than black|8
        GENERAL|Heavenly delusions|10
        GENERAL|Wistoria: Wand and Sword|10
        GENERAL|Nippon Sangoku: The Three Nations of the Crimson Sun|8
        GENERAL|Takopi's Original Sin|9
        GENERAL|Hells paradise|10
        GENERAL|Jujutsu kaisen|9
        GENERAL|Solo Leveling|10
        GENERAL|Gachiakuta|8
        GENERAL|Call of the night|10
        GENERAL|Death note|10
        GENERAL|Marriagetoxin|9
        GENERAL|Gosick|6
        GENERAL|Dorohedoro|5
        GENERAL|Kabaneri of the Iron Fortress|10
        GENERAL|Charlotte|10
        GENERAL|Bubble|8
        GENERAL|Chained Soldier|10
        GENERAL|Dan da dan|10
        GENERAL|The Witch and the Beast|10
        GENERAL|91 days|10
        GENERAL|Highschool dxd|10
        GENERAL|Beyound the boundary|8
        GENERAL|Love of Kill|10
        GENERAL|Daemons of the Shadow Realm|6
        GENERAL|The testament of sister new devil|8
        GENERAL|Fate/stay night|7
        ROMANCE|Clannad|9
        ROMANCE|Silent voice|10
        ROMANCE|Rascal does not dream|9
        ROMANCE|Your lie in April|10
        ROMANCE|Fruits Basket|8
        ROMANCE|Blue spring ride|10
        ROMANCE|Golden time|9
        ROMANCE|Love Through a Prism|10
        ROMANCE|White album 2|10
        ROMANCE|Oregairu|9
        ROMANCE|Blue box|10
        ROMANCE|Tunnel to summer|10
        ROMANCE|My dress up darling|10
        ROMANCE|The dangers on my heart|10
        ROMANCE|I Made Friends with the Second Prettiest Girl in My Class|10
        ROMANCE|ReLife|10
        ROMANCE|Chitose is rAmune botle|10
        ROMANCE|Say "I love you"|10
        ROMANCE|Josee, the Tiger and the Fish|9
        ROMANCE|Call of the night|10
        ROMANCE|World end|10
        ROMANCE|More than married couple|10
        ROMANCE|Our dating story|10
        ROMANCE|The angel next door spoils me rotten|8
        ROMANCE|Chivalry of a failed knight|10
        ROMANCE|A sign of Affection|10
        ROMANCE|My love story with yamada kun|8
        ROMANCE|You and I Are Polar Opposites|8
        ROMANCE|Love and Lies|10
        ROMANCE|Hokaido gals|10
        ROMANCE|My Awkard senpai|10
        ROMANCE|Days with my stepsister|9
        ROMANCE|Horimiya|10
        ROMANCE|The Quintessential Quintuplets|10
        ROMANCE|The girl i like forgot her glasses|8
        ROMANCE|alya hides her feelings in russian|10
        ROMANCE|Maid-sama!|6
        ROMANCE|5 centimeter per second|5
        ROMANCE|Masamune kuns revenge|5
        ROMANCE|Wotakoi|6
        MANGA|Fire Punch|10
        MANGA|Ajin: Demi-Human|10
        MANGA|Three Days of Happiness|10
        MANGA|Gannibal|8
        MANGA|Black Sesame Salt and Custard Pudding|10
        MANGA|Chainsaw Man|10
        MANGA|Look Back|10
        MANGA|Choujin X|7
        MANGA|Homunculus|8
    """.trimIndent()

    val ENTRIES: List<Entry> = RAW.lineSequence()
        .filter { it.isNotBlank() }
        .map { line ->
            val (type, title, rating) = line.split('|', limit = 3)
            Entry(ListType.valueOf(type), title, rating.toInt())
        }
        .onEach { require(EnjoymentRating.isValid(it.rating)) }
        .toList()

    fun find(listType: ListType, title: String): Int? = ENTRIES.firstOrNull {
        it.listType == listType && it.title.equals(title.trim(), ignoreCase = true)
    }?.rating
}
