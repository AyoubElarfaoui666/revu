package org.rivu.app

import java.util.Locale

internal data class DiscoveryLanguage(
    val hint: String, val podcast: String, val live: String, val shorts: String,
    val topics: List<String>, val songs: String
)

internal val discoveryLanguages = """
en|in English|podcast full episode|live now|short videos|science documentary|technology explained|history documentary|cooking recipe|programming tutorial|space exploration|wildlife|travel guides|sports highlights|art lessons|gardening|home repair|popular songs
zh|中文|播客完整版|正在直播|短视频|科学纪录片|科技解说|历史纪录片|家常菜做法|编程教程|太空探索|野生动物|旅行攻略|体育集锦|绘画教学|园艺|家居维修|流行歌曲
hi|हिंदी में|हिंदी पॉडकास्ट|लाइव अभी|छोटे वीडियो|विज्ञान वृत्तचित्र|तकनीक की जानकारी|इतिहास वृत्तचित्र|खाना बनाने की विधि|प्रोग्रामिंग सीखें|अंतरिक्ष अन्वेषण|वन्यजीव|यात्रा गाइड|खेल हाइलाइट्स|चित्रकला सीखें|बागवानी|घर की मरम्मत|लोकप्रिय गाने
es|en español|podcast episodio completo|en vivo ahora|vídeos cortos|documental de ciencia|tecnología explicada|documental de historia|recetas de cocina|curso de programación|exploración espacial|vida silvestre|guías de viaje|resumen deportivo|clases de dibujo|jardinería|reparaciones del hogar|canciones populares
ar|بالعربية|بودكاست حلقة كاملة|بث مباشر الآن|فيديوهات قصيرة|وثائقي علمي|شرح التقنية|وثائقي تاريخي|وصفات طبخ|تعلم البرمجة|استكشاف الفضاء|الحياة البرية|دليل السفر|ملخصات رياضية|تعلم الرسم|البستنة|إصلاحات منزلية|أغاني مشهورة
fr|en français|podcast épisode complet|en direct|vidéos courtes|documentaire scientifique|technologie expliquée|documentaire historique|recette de cuisine|cours de programmation|exploration spatiale|animaux sauvages|guides de voyage|résumés sportifs|cours de dessin|jardinage|bricolage maison|chansons populaires
bn|বাংলায়|বাংলা পডকাস্ট|সরাসরি সম্প্রচার|ছোট ভিডিও|বিজ্ঞান তথ্যচিত্র|প্রযুক্তি পরিচিতি|ইতিহাস তথ্যচিত্র|রান্নার রেসিপি|প্রোগ্রামিং শিখুন|মহাকাশ অভিযান|বন্যপ্রাণী|ভ্রমণ গাইড|খেলার হাইলাইটস|আঁকা শেখা|বাগান করা|বাড়ি মেরামত|জনপ্রিয় গান
pt|em português|podcast episódio completo|ao vivo agora|vídeos curtos|documentário científico|tecnologia explicada|documentário histórico|receitas de cozinha|curso de programação|exploração espacial|vida selvagem|guias de viagem|melhores momentos do esporte|aulas de desenho|jardinagem|reparos domésticos|músicas populares
ru|на русском|подкаст полный выпуск|прямой эфир|короткие видео|научный документальный фильм|обзор технологий|исторический документальный фильм|кулинарные рецепты|уроки программирования|исследование космоса|дикая природа|путеводитель|обзор спорта|уроки рисования|садоводство|ремонт дома|популярные песни
ur|اردو میں|اردو پوڈکاسٹ|براہ راست نشریات|مختصر ویڈیوز|سائنسی دستاویزی فلم|ٹیکنالوجی کی معلومات|تاریخی دستاویزی فلم|کھانے کی ترکیب|پروگرامنگ سیکھیں|خلائی تحقیق|جنگلی حیات|سفر کی رہنمائی|کھیلوں کی جھلکیاں|ڈرائنگ سیکھیں|باغبانی|گھر کی مرمت|مقبول گانے
id|bahasa Indonesia|podcast lengkap|siaran langsung|video pendek|dokumenter sains|penjelasan teknologi|dokumenter sejarah|resep masakan|belajar pemrograman|eksplorasi luar angkasa|satwa liar|panduan wisata|sorotan olahraga|belajar menggambar|berkebun|perbaikan rumah|lagu populer
de|auf Deutsch|Podcast ganze Folge|Livestream jetzt|kurze Videos|Wissenschaft Doku|Technik erklärt|Geschichte Doku|Kochrezepte|Programmieren lernen|Weltraumforschung|Wildtiere|Reiseführer|Sport Highlights|Zeichnen lernen|Gartenarbeit|Heimwerken|beliebte Lieder
ja|日本語|ポッドキャスト|ライブ配信中|ショート動画|科学ドキュメンタリー|技術解説|歴史ドキュメンタリー|料理レシピ|プログラミング入門|宇宙探査|野生動物|旅行ガイド|スポーツハイライト|絵の描き方|ガーデニング|家の修理|人気曲
tr|Türkçe|podcast tam bölüm|canlı yayın|kısa videolar|bilim belgeseli|teknoloji incelemesi|tarih belgeseli|yemek tarifleri|programlama dersleri|uzay araştırmaları|vahşi yaşam|gezi rehberi|spor özetleri|çizim dersleri|bahçecilik|ev tamiri|popüler şarkılar
ko|한국어|팟캐스트 전체|실시간 방송|짧은 동영상|과학 다큐멘터리|기술 설명|역사 다큐멘터리|요리 레시피|프로그래밍 강좌|우주 탐사|야생 동물|여행 가이드|스포츠 하이라이트|그림 강좌|정원 가꾸기|집 수리|인기곡
vi|tiếng Việt|podcast trọn tập|trực tiếp|video ngắn|phim tài liệu khoa học|giải thích công nghệ|phim tài liệu lịch sử|công thức nấu ăn|học lập trình|khám phá vũ trụ|động vật hoang dã|cẩm nang du lịch|điểm tin thể thao|học vẽ|làm vườn|sửa nhà|bài hát nổi tiếng
ta|தமிழில்|தமிழ் பாட்காஸ்ட்|நேரலை|குறும்படங்கள்|அறிவியல் ஆவணப்படம்|தொழில்நுட்ப விளக்கம்|வரலாற்று ஆவணப்படம்|சமையல் குறிப்புகள்|நிரலாக்கம் கற்க|விண்வெளி ஆராய்ச்சி|வனவிலங்குகள்|பயண வழிகாட்டி|விளையாட்டு சிறப்பம்சங்கள்|ஓவியம் கற்க|தோட்டக்கலை|வீட்டு பழுது|பிரபலமான பாடல்கள்
te|తెలుగులో|తెలుగు పాడ్‌కాస్ట్|ప్రత్యక్ష ప్రసారం|చిన్న వీడియోలు|సైన్స్ డాక్యుమెంటరీ|సాంకేతిక వివరణ|చరిత్ర డాక్యుమెంటరీ|వంటకాలు|ప్రోగ్రామింగ్ పాఠాలు|అంతరిక్ష పరిశోధన|వన్యప్రాణులు|ప్రయాణ మార్గదర్శి|క్రీడా విశేషాలు|చిత్రలేఖనం|తోటపని|ఇంటి మరమ్మతులు|జనాదరణ పొందిన పాటలు
mr|मराठीत|मराठी पॉडकास्ट|थेट प्रक्षेपण|लहान व्हिडिओ|विज्ञान माहितीपट|तंत्रज्ञान माहिती|इतिहास माहितीपट|पाककृती|प्रोग्रामिंग शिका|अवकाश संशोधन|वन्यजीव|प्रवास मार्गदर्शक|क्रीडा ठळक क्षण|चित्रकला शिका|बागकाम|घर दुरुस्ती|लोकप्रिय गाणी
it|in italiano|podcast episodio completo|in diretta|video brevi|documentario scientifico|tecnologia spiegata|documentario storico|ricette di cucina|corso di programmazione|esplorazione spaziale|animali selvatici|guide di viaggio|sintesi sportive|lezioni di disegno|giardinaggio|riparazioni domestiche|canzoni popolari
ary|بالدارجة المغربية|بودكاست مغربي|مباشر المغرب|فيديوهات مغربية قصيرة|علوم بالدارجة|تقنية بالدارجة|تاريخ بالدارجة|شهيوات مغربية|تعلم البرمجة بالدارجة|الفضاء بالدارجة|حيوانات برية بالدارجة|سفر فالمغرب|ملخص الرياضة المغربية|تعلم الرسم بالدارجة|الفلاحة المغربية|إصلاحات الدار|أغاني مغربية
""".trim().lines().associate {
    val fields = it.split('|')
    fields.first() to DiscoveryLanguage(fields[1], fields[2], fields[3], fields[4], fields.subList(5, fields.lastIndex), fields.last())
}

internal fun languageCode(tag: String) = when (val code = tag.trim().lowercase(Locale.ROOT).substringBefore('-').substringBefore('_')) {
    "in" -> "id"
    else -> code
}

internal fun deviceLanguage() = languageCode(Locale.getDefault().language).takeIf { it in discoveryLanguages } ?: "en"

internal val countryCodes by lazy { (Locale.getISOCountries().toSet() + "XK").sorted() }

internal fun validRegion(value: String) = value.uppercase(Locale.ROOT).takeIf { it in countryCodes }
    ?: Locale.getDefault().country.takeIf { it in countryCodes } ?: "US"

internal fun LibraryData.discoveryCodes(): List<String> {
    val blocked = prefs.excludedLanguages.map(::languageCode).toSet()
    fun eligible(code: String) = code in discoveryLanguages && code !in blocked && !(code == "ary" && "ar" in blocked)
    return RecommendationEngine.inferredUserLanguages(this).map(::languageCode).distinct().filter(::eligible)
        .ifEmpty { (listOf(deviceLanguage(), "en") + discoveryLanguages.keys).filter(::eligible).take(1) }
}
