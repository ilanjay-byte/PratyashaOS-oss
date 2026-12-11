package com.agentos.core.nutrition

/**
 * AGENTOS_NUTRITION_PLAN.md Phase 3 — words that make "I had …" a meal rather than a call, a run
 * or a meeting. The classifier can't load the food database (it's an app asset), so this list is
 * kept here; FoodVocabularyTest fails if an alias word in the database is missing from it.
 */
object FoodVocabulary {
    val WORDS: Set<String> = setOf(
        "alasande", "almond", "almonds", "aloo", "americano", "anda", "annam", "appalam", "apple", "apples",
        "aval", "avalakki", "bajji", "banana", "bananas", "barfi", "beans", "beer", "bhaji", "bhajji",
        "bhujia", "biryani", "biscuit", "bonda", "bread", "bun", "burfi", "burger", "butter", "buttermilk",
        "cake", "carrot", "cashew", "cashews", "cereal", "chaas", "chai", "chakli", "chakri", "chana",
        "channa", "chapathi", "chapati", "chappathi", "chappati", "chawal", "cheese", "chhaas", "chhole",
        "chicken", "chikoo", "chips", "chocolate", "chole", "chutney", "coffee", "cola", "cookie", "cookies",
        "corn", "cornflakes", "cucumber", "curd", "curry", "daal", "daddojanam", "dahi", "dal", "dates",
        "dhaal", "dhal", "dhokla", "dosa", "dosai", "egg", "eggs", "espresso", "fish", "frankie", "fries",
        "fruit", "fulka", "ghee", "granola", "grape", "grapes", "guava", "gulab", "halwa", "honey", "huli",
        "icecream", "idli", "idly", "jalebi", "jam", "jeera", "juice", "kaapi", "kachori", "kadhi", "kadi",
        "kaju", "kapi", "karamani", "katli", "katri", "kebab", "kheer", "khichdi", "khichri", "kichdi",
        "kulambu", "kuzhambu", "laddu", "ladoo", "lassi", "latte", "lentil", "lentils", "lobia", "majjige",
        "makhani", "mango", "mangoes", "matta", "milk", "milkshake", "mithai", "mixture", "momo", "momos",
        "mor", "mosaranna", "mosaru", "muesli", "murukku", "muruku", "mutton", "naan", "namkeen", "noodle",
        "noodles", "nuts", "oatmeal", "oats", "omelet", "omelette", "orange", "oranges", "pakoda", "pakora",
        "palak", "palya", "paneer", "papad", "papadum", "papaya", "parantha", "paratha", "paruppu", "pasta",
        "pav", "payasam", "peanut", "peas", "phulka", "pilaf", "pineapple", "pizza", "poha", "pohe",
        "pomegranate", "pongal", "poori", "poriyal", "potato", "potatoes", "pulao", "puri", "ragi", "raita",
        "rajma", "rasam", "rice", "roti", "saaru", "sabji", "sabzi", "sadam", "salad", "sambar", "sambhar",
        "samosa", "sandwich", "sapota", "shake", "smoothie", "soda", "soup", "sprouts", "subzi", "sweet",
        "sweets", "tadka", "tandoori", "tea", "thayir", "thenkuzhal", "thepla", "tikka", "toast", "tomato",
        "upma", "uppittu", "vada", "vadai", "walnuts", "watermelon", "wheat", "wine", "yoghurt", "yogurt",
    )

    /** Regex alternation of [WORDS] (letters only, so no escaping), longest first. */
    val ALTERNATION: String = WORDS.sortedByDescending { it.length }.joinToString("|")
}
