package com.example.animelist

/**
 * Private explanations of selected tier placements. They stay off list cards and are exposed only
 * when the user copies a tier list or sends that list as context to AI.
 */
object OpinionNotes {
    data class Seed(
        val listType: ListType,
        val title: String,
        val text: String,
        val aliases: List<String> = emptyList(),
    ) {
        val allTitles: List<String> get() = listOf(title) + aliases
    }

    const val AI_EXPLANATION =
        "Wyjaśnienia opinii użytkownika uzasadniają miejsca tytułów na tier liście. " +
            "Traktuj je jako precyzyjny sygnał gustu i uwzględniaj razem z tierem oraz oceną przyjemności."

    val SEEDS: List<Seed> = listOf(
        Seed(
            ListType.GENERAL,
            "Death Note",
            "Anime oglądało mi się bardzo dobrze i sprawiło mi ogromną przyjemność, jednak jego fabuła ma dość prostą konstrukcję. Cała historia opiera się głównie na trzech lub czterech megageniuszach, którzy praktycznie nie popełniają żadnych błędów.",
        ),
        Seed(
            ListType.GENERAL,
            "Steins;Gate",
            "Anime ma genialną, kompleksową fabułę połączoną z rozbudowanym światem. Niestety początek był dla mnie tragicznie nudny, przez co oglądanie momentami było męczące, ale z czasem historia coraz bardziej się rozkręcała.",
        ),
        Seed(
            ListType.GENERAL,
            "Fire Force",
            "Największymi zaletami tego anime są kompleksowość fabuły oraz tajemniczość, która towarzyszy całej historii. Wszystko to zostało połączone ze świetnym przekazem i bardzo dobrą akcją, tworząc znakomitą całość.",
        ),
        Seed(
            ListType.GENERAL,
            "Dorohedoro",
            "Bardzo nie lubię, kiedy komediowość jest łączona z mroczną, psychologiczną fabułą. W Dorohedoro właśnie takie połączenie najbardziej przeszkadzało mi podczas oglądania.",
        ),
        Seed(
            ListType.GENERAL,
            "Darling in the Franxx",
            "Zakończenie było dość średnie i moim zdaniem nie wykorzystało pełnego potencjału historii. Mimo tego złożoność fabuły, świetne relacje między bohaterami oraz emocje sprawiają, że uważam to anime za naprawdę znakomite.",
        ),
        Seed(
            ListType.GENERAL,
            "Gosick",
            "Anime ma całkiem dobrą fabułę i znakomite zakończenie, które naprawdę poruszyło moje serce. Niestety przez większość czasu oglądanie było dość ciężkie, ponieważ wiele momentów bardzo mnie nudziło. Możliwe, że ocena przyjemności 7/10 byłaby bardziej odpowiednia niż 6/10.",
        ),
        Seed(
            ListType.GENERAL,
            "91 Days",
            "Anime przedstawia dość prostą historię zemsty, która nie wyróżnia się szczególnie ciekawą konstrukcją fabularną. Bohaterowie również nie byli dla mnie wystarczająco interesujący, aby ocenić tę produkcję wyżej.",
        ),
        Seed(
            ListType.GENERAL,
            "Tokyo Ghoul",
            "Było to dopiero moje drugie obejrzane anime, dlatego możliwe, że oceniam je trochę zbyt wysoko. Fabuła jest genialna, chociaż w niektórych momentach brakuje jej sensu i odpowiedniej logiki. Mimo tego bardzo cenię świetne postacie, psychologię oraz akcję.",
        ),
        Seed(
            ListType.GENERAL,
            "Call of the Night",
            "W ogólnej tierliście anime znajduje się w A między innymi ze względu na dobrą akcję. Natomiast w rankingu romansów umieściłem je w S, ponieważ tam oceniam wyłącznie jakość wątku romantycznego.",
        ),
        Seed(
            ListType.GENERAL,
            "Erased",
            "Erased jest dla mnie po prostu o dziesięć poziomów lepsze od Charlotte. Różnica między tymi anime jest dla mnie tak ogromna, że nawet nie widzę sensu ich szczegółowo porównywać.",
        ),
        Seed(
            ListType.GENERAL,
            "Charlotte",
            "Mimo że oglądanie Charlotte sprawiło mi maksymalną przyjemność, nie uważam tego anime za porównywalne jakościowo z Erased. Erased jest według mnie o wiele lepszą produkcją.",
        ),
        Seed(
            ListType.ROMANCE,
            "Horimiya",
            "Anime jest dla mnie zwykłym slice of life, któremu brakuje konkretnej fabuły. Bohaterowie bardzo szybko zostają parą, a ich relacja przez resztę historii nie rozwija się w wystarczająco interesujący sposób.",
        ),
        Seed(
            ListType.ROMANCE,
            "The Quintessential Quintuplets",
            "Anime oglądało mi się znakomicie, jednak praktycznie nie występuje w nim rozwój głównego bohatera, który od początku do końca zachowuje się tak samo, mimo że pięć dziewczyn jest w nim zakochanych. Nawet po ślubie jego relacja z żoną wygląda bardzo nienaturalnie, ponieważ brakuje między nimi zwykłych romantycznych gestów, takich jak trzymanie się za ręce, przytulanie czy pocałunki. Szczególnie dziwne jest to, że podczas miesiąca miodowego zachowują się bardziej jak obcy ludzie niż małżeństwo.",
        ),
        Seed(
            ListType.ROMANCE,
            "Alya Sometimes Hides Her Feelings in Russian",
            "Anime oglądało mi się bardzo przyjemnie, jednak jego największym problemem jest praktycznie całkowity brak rozwoju fabuły. Historia kończy się niemal w tym samym miejscu, w którym się rozpoczęła. Możliwe, że po drugim sezonie ocenię je znacznie wyżej.",
            aliases = listOf("alya hides her feelings in russian"),
        ),
        Seed(
            ListType.ROMANCE,
            "Fruits Basket",
            "Największą zaletą Fruits Basket jest ogromna głębia psychologiczna i emocjonalna, dzięki której uważam to anime za wyjątkowe. Niestety przez trzy sezony historia staje się dość powtarzalna, ponieważ z odcinka na odcinek poznajemy kolejnych członków rodziny oraz ich przeszłość. Właśnie ta powtarzalność sprawia, że niektóre inne romanse podobały mi się bardziej.",
        ),
        Seed(
            ListType.ROMANCE,
            "5 Centimeters per Second",
            "Nie dostrzegam w tym anime żadnego konkretnego celu ani wyraźnej fabuły. Mam wrażenie, że ta historia po prostu istnieje, ale nie prowadzi do niczego szczególnego.",
            aliases = listOf("5 centimeter per second"),
        ),
        Seed(
            ListType.ROMANCE,
            "Wotakoi",
            "Największym problemem tego anime jest dla mnie praktycznie całkowity brak odczuwalnego romansu. Główna para zachowuje się bardziej jak zwykli znajomi niż jak ludzie będący w romantycznym związku.",
        ),
        Seed(
            ListType.ROMANCE,
            "A Sign of Affection",
            "Jest to zwykły, przyjemny i komfortowy romans, który jednak nie oferuje niczego szczególnie wyjątkowego. Brakuje mi w nim mocniejszych emocji, które mogłyby wyróżnić tę historię na tle innych romansów.",
        ),
        Seed(
            ListType.ROMANCE,
            "My Dress-Up Darling",
            "Najbardziej podoba mi się to, że z odcinka na odcinek bohaterowie coraz bardziej się w sobie zakochują. Dzięki temu ich relacja nieustannie się rozwija, a wątek romantyczny stopniowo posuwa się do przodu.",
            aliases = listOf("My dress up darling"),
        ),
        Seed(
            ListType.MANGA,
            "Fire Punch",
            "Fire Punch ma bardzo dobrą fabułę, świetnie napisane postacie oraz dobrą akcję. Wszystkie nietypowe wydarzenia i zachowania bohaterów mają swoje konkretne powody, dlatego nie uważam ich za przypadkowe czy nieuzasadnione.",
        ),
        Seed(
            ListType.MANGA,
            "Chainsaw Man",
            "Pierwsza część mangi ma dość prostą fabułę i postacie, ale nadrabia to bardzo dobrą akcją. Niestety w drugiej części fabuła staje się słaba, a akcja, która wcześniej była jedną z największych zalet, również spada do przeciętnego poziomu.",
        ),
        Seed(
            ListType.MANGA,
            "Homunculus",
            "Na początku mangi główny bohater sprawia wrażenie zwyczajnego człowieka, jednak już w trzecim i czwartym tomie jego zachowanie nagle staje się skrajnie niepokojące. Pojawiają się drastyczne wydarzenia, w tym przemoc seksualna, a przemiana bohatera wydaje mi się zbyt gwałtowna i niewystarczająco uzasadniona.",
        ),
    )

    fun find(listType: ListType, title: String): String? = SEEDS.firstOrNull { seed ->
        seed.listType == listType && seed.allTitles.any {
            it.equals(title.trim(), ignoreCase = true)
        }
    }?.text

    fun normalized(text: String?): String? = text?.trim()?.takeIf { it.isNotEmpty() }

    fun appendForCopy(out: StringBuilder, item: AnimeItem) {
        normalized(item.opinionNote)?.let { out.appendLine("   Wyjaśnienie opinii: $it") }
    }

    fun appendForAi(out: StringBuilder, item: AnimeItem) {
        normalized(item.opinionNote)?.let { out.appendLine("   Wyjaśnienie opinii użytkownika: $it") }
    }
}
