package com.sentup.android.ml

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import com.sentup.android.data.Song
import com.sentup.android.data.VpnResilientNetwork
import com.sentup.android.ml.GenreClassifierMlEngine.MusicGenre
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.net.URLEncoder
import java.nio.LongBuffer
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.exp
import kotlin.math.sqrt
import org.json.JSONArray

/**
 * Real on-device multilingual semantic embedding engine powered by ONNX Runtime Android
 * and `Xenova/multilingual-e5-small` (12-layer 384D quantized Transformer).
 *
 * Understands arbitrary Turkish/English mood words, slang, idioms, and life scenarios by
 * projecting `"query: ..."` into 384D E5 semantic space and matching cosine similarity
 * against 20 pre-computed human scenarios + 22 major World/Turkish music genres.
 */
object ZeroShotMoodNliEngine {

    private const val MODEL_URL =
        "https://huggingface.co/Xenova/multilingual-e5-small/resolve/main/onnx/model_quantized.onnx"
    private const val TOKENIZER_URL =
        "https://huggingface.co/Xenova/multilingual-e5-small/resolve/main/tokenizer.json"

    private const val MODEL_DIR_NAME = "ml_models/multilingual-e5-small"
    private const val LEGACY_MODEL_DIR_NAME = "ml_models/xnli-minilm-v2"
    private const val MODEL_FILE_NAME = "model_quantized.onnx"
    private const val TOKENIZER_FILE_NAME = "tokenizer.json"

    private const val MIN_MODEL_BYTES = 50L * 1024L * 1024L
    private const val MIN_TOKENIZER_BYTES = 5L * 1024L * 1024L

    enum class MoodArchetype(
        val displayNameTr: String,
        val passageText: String,
        val searchDescriptors: String,
        val preferredDurationMs: LongRange?,
    ) {
        Melancholic(
            displayNameTr = "Hüzünlü & Efkarlı",
            passageText = "passage: hüzün, keder, üzüntü, ağlamak, gözyaşı, ayrılık, aşk acısı, efkar, dert, yalnızlık, hayal kırıklığı, kırık kalp, melankoli, duygusal yavaş müzik, sad melancholic heartbreak emotional crying lonely music",
            searchDescriptors = "duygusal hüzünlü slow",
            preferredDurationMs = 200_000L..320_000L,
        ),
        Romantic(
            displayNameTr = "Romantik & Aşk",
            passageText = "passage: aşk, romantizm, sevgili, tutku, özlem, sarılmak, mum ışığı, akşam yemeği, ilk dans, romantik slow şarkılar, love romance passionate date night slow romantic songs",
            searchDescriptors = "romantik aşk şarkıları",
            preferredDurationMs = 185_000L..290_000L,
        ),
        Happy(
            displayNameTr = "Mutlu & Neşeli",
            passageText = "passage: mutluluk, neşe, sevinç, keyifli, gülümseme, pozitif enerji, iyi hissetmek, bahar, umut, eğlenceli şarkılar, happy joyful upbeat feel good cheerful positive music",
            searchDescriptors = "neşeli mutlu pozitif hit",
            preferredDurationMs = 150_000L..230_000L,
        ),
        AngryRebel(
            displayNameTr = "Öfkeli & Asi",
            passageText = "passage: öfke, sinir, kızgınlık, stres atma, isyan, kavga, patlama, sert yüksek sesli müzik, agresif, angry rage furious rebellion aggressive intense heavy loud music",
            searchDescriptors = "sert agresif yüksek tempo",
            preferredDurationMs = 150_000L..260_000L,
        ),
        Workout(
            displayNameTr = "Spor & Antrenman",
            passageText = "passage: spor, fitness, gym, ağırlık kaldırma, koşu, kardiyo, antrenman, ter, gaza gelmek, yüksek motivasyon, adrenalin, workout gym running cardio fitness high energy pump music",
            searchDescriptors = "spor antrenman motivasyon enerjik",
            preferredDurationMs = 135_000L..225_000L,
        ),
        StudyFocus(
            displayNameTr = "Odaklanma & Çalışma",
            passageText = "passage: ders çalışma, sınav, kütüphane, kodlama, yazılım, iş odaklanma, derin konsantrasyon, verimlilik, dikkat, sözsüz sakin akış, study exam coding work deep focus concentration music",
            searchDescriptors = "odaklanma çalışma enstrümantal lofi",
            preferredDurationMs = 150_000L..360_000L,
        ),
        CoffeeReading(
            displayNameTr = "Kahve & Kitap",
            passageText = "passage: kahve, kafe, kitap okuma, pazar sabahı, huzurlu köşe, sohbet, sıcak içecek, loş mekan, cafe coffee shop reading books relaxed acoustic chill background music",
            searchDescriptors = "kafe akustik caz chill",
            preferredDurationMs = 165_000L..280_000L,
        ),
        SleepMeditation(
            displayNameTr = "Uyku & Meditasyon",
            passageText = "passage: uyku, uykuya dalma, gece dinlenme, meditasyon, nefes, yoga, spa, şifa, zihin boşaltma, derin rahatlama, sleep bedtime insomnia meditation yoga calm peaceful healing ambient",
            searchDescriptors = "uyku rahatlama ambient piyano",
            preferredDurationMs = 180_000L..420_000L,
        ),
        NightDrive(
            displayNameTr = "Gece Sürüşü",
            passageText = "passage: gece sürüşü, araba kullanmak, boş yol, şehir ışıkları, gece yarısı, karanlık, neon, yalnız sürüş, atmosferik gece müziği, night drive midnight car cruise city lights dark synthwave",
            searchDescriptors = "gece sürüşü atmosferik deep",
            preferredDurationMs = 185_000L..320_000L,
        ),
        RoadTrip(
            displayNameTr = "Uzun Yol & Seyahat",
            passageText = "passage: uzun yol, seyahat, otobüs, uçak, tren, yol manzarası, arkadaşlarla yolculuk, özgürlük, tatil yolu, road trip highway travel journey adventure driving playlist",
            searchDescriptors = "yol şarkıları seyahat",
            preferredDurationMs = 180_000L..270_000L,
        ),
        PartyDance(
            displayNameTr = "Parti & Dans",
            passageText = "passage: parti, gece kulübü, dans etmek, eğlence, kutlama, doğum günü, dj set, yüksek bas, sabaha kadar dans, party club dancing nightlife dj celebration festival",
            searchDescriptors = "parti dans club hit",
            preferredDurationMs = 140_000L..220_000L,
        ),
        SummerBeach(
            displayNameTr = "Yaz & Sahil",
            passageText = "passage: yaz, deniz, plaj, sahil, güneş, tatil, sıcak hava, havuz partisi, günbatımı, tropikal, summer beach ocean sun vacation tropical sunset pool vibes",
            searchDescriptors = "yaz hitleri sahil tatil",
            preferredDurationMs = 150_000L..225_000L,
        ),
        RainAutumn(
            displayNameTr = "Yağmur & Sonbahar",
            passageText = "passage: yağmur, sonbahar, kış, pencere kenarı, gri bulutlar, soğuk hava, battaniye, nostaljik kasvet, rainy day autumn winter cozy window overcast moody acoustic",
            searchDescriptors = "yağmurlu gün sonbahar akustik",
            preferredDurationMs = 190_000L..310_000L,
        ),
        MorningWakeup(
            displayNameTr = "Sabah & Uyanış",
            passageText = "passage: sabah, uyanmak, kahvaltı, güne başlangıç, duş, işe gidiş, taze enerji, günaydın, morning wakeup breakfast shower commute fresh start energy",
            searchDescriptors = "sabah enerjisi pozitif",
            preferredDurationMs = 155_000L..235_000L,
        ),
        HomeChores(
            displayNameTr = "Ev & Mutfak Modu",
            passageText = "passage: ev temizliği, yemek yapma, mutfak, ütü, günlük ev işleri, eşlik edip şarkı söyleme, hareketli keyifli akış, cleaning cooking chores home sing along",
            searchDescriptors = "eşlik edilecek hareketli pop",
            preferredDurationMs = 160_000L..240_000L,
        ),
        GamingCyberpunk(
            displayNameTr = "Oyun & Cyberpunk",
            passageText = "passage: bilgisayar oyunu, rekabetçi maç, espor, fütüristik, uzay, cyberpunk, bilim kurgu, hız, aksiyon, yüksek tempo elektronik, gaming esports cyberpunk sci fi action fast beat",
            searchDescriptors = "oyun phonk elektronik synthwave",
            preferredDurationMs = 120_000L..230_000L,
        ),
        Nostalgic(
            displayNameTr = "Nostalji & Anılar",
            passageText = "passage: nostalji, geçmiş günler, çocukluk, lise yılları, 80ler, 90lar, 2000ler, eski sevgili anıları, unutulmayan eski klasikler, nostalgia memories childhood retro 90s 80s classic throwbacks",
            searchDescriptors = "90lar 2000ler nostalji klasikler",
            preferredDurationMs = 195_000L..310_000L,
        ),
        MeyhaneSohbet(
            displayNameTr = "Meyhane & Sohbet",
            passageText = "passage: meyhane, rakı sofrası, akşam masası, dertleşme, dostlarla muhabbet, fasıl, taverna, efkarlı türkü ve sanat müziği, turkish tavern dinner conversation",
            searchDescriptors = "meyhane fasıl arabesk türkü",
            preferredDurationMs = 200_000L..340_000L,
        ),
        EpicCinematic(
            displayNameTr = "Epik & Sinematik",
            passageText = "passage: epik, sinematik, film müziği, destansı, orkestra, motivasyon konuşması, kahramanlık, görkemli, karanlık drama, epic cinematic soundtrack trailer orchestra dramatic hero",
            searchDescriptors = "epik sinematik soundtrack",
            preferredDurationMs = 180_000L..360_000L,
        ),
        CasualWalk(
            displayNameTr = "Günlük Yürüyüş & Akış",
            passageText = "passage: yürüyüş, sokaklarda dolaşmak, metro, otobüs, kulaklıkla şehir turu, rahat günlük dinleme, casual walking city commute headphones everyday chill flow",
            searchDescriptors = "yürüyüş günlük mix",
            preferredDurationMs = 165_000L..250_000L,
        ),
    }

    private data class GenrePrototypePassage(
        val genre: MusicGenre,
        val displayNameTr: String,
        val passageText: String,
        val searchTerm: String,
    )

    private val genrePrototypes: List<GenrePrototypePassage> = listOf(
        GenrePrototypePassage(
            MusicGenre.Pop,
            "Türkçe Pop",
            "passage: türkçe pop, türk pop şarkıları, tarkan, sezen aksu, güncel türkçe hitler, yaz popu, turkish pop hits",
            "türkçe pop hit",
        ),
        GenrePrototypePassage(
            MusicGenre.Pop,
            "Yabancı Pop & Hit",
            "passage: global pop music, billboard hot 100, dance pop, synth pop, ingilizce popüler hit şarkılar, mainstream radio pop",
            "pop hits top songs",
        ),
        GenrePrototypePassage(
            MusicGenre.AnadoluRock,
            "Anadolu Rock",
            "passage: anadolu rock, türkçe rock, duman, mor ve ötesi, teoman, barış manço, cem karaca, alternatif türkçe rock grupları, anatolian rock",
            "anadolu rock türkçe rock",
        ),
        GenrePrototypePassage(
            MusicGenre.RockMetal,
            "Rock & Alternatif",
            "passage: rock, alternative rock, indie rock, classic rock, britpop, grunge, elektro gitar, davul, rock ballads",
            "alternative classic rock",
        ),
        GenrePrototypePassage(
            MusicGenre.RockMetal,
            "Heavy Metal & Punk",
            "passage: heavy metal, thrash metal, nu metal, metalcore, punk rock, hardcore, sert gitar riff, agresif yüksek tempo, metal punk",
            "heavy metal hard rock",
        ),
        GenrePrototypePassage(
            MusicGenre.RapHipHop,
            "Türkçe Rap & Trap",
            "passage: türkçe rap, türkçe trap, ceza, sagopa kajmer, ezhel, sokak rap, melankolik rap, türkçe drill, turkish rap trap",
            "türkçe rap trap",
        ),
        GenrePrototypePassage(
            MusicGenre.RapHipHop,
            "Yabancı Hip-Hop & Drill",
            "passage: hip hop, american rap, uk drill, boom bap, gangsta rap, trap beats, freestyle, bass hip-hop",
            "hip hop rap drill",
        ),
        GenrePrototypePassage(
            MusicGenre.ArabeskFantezi,
            "Arabesk & Fantezi",
            "passage: arabesk, fantezi müzik, damar şarkılar, müslüm gürses, ibrahim tatlıses, bergen, orhan gencebay, ayrılık efkar arabesk",
            "arabesk fantezi damar",
        ),
        GenrePrototypePassage(
            MusicGenre.ArabeskFantezi,
            "Türkü & Halk Müziği",
            "passage: türkü, türk halk müziği, bağlama, saz, bozlak, neşet ertaş, deyiş, özgün müzik, anadolu türküleri, turkish folk",
            "türkü halk müziği bağlama",
        ),
        GenrePrototypePassage(
            MusicGenre.ClassicalInstrumental,
            "Türk Sanat Müziği",
            "passage: türk sanat müziği, fasıl, ud, kanun, ney, zeki müren, müzeyyen senar, klasik türk musikisi, nostaljik meyhane fasıl",
            "türk sanat müziği fasıl",
        ),
        GenrePrototypePassage(
            MusicGenre.ElectronicDance,
            "Elektronik & House",
            "passage: elektronik müzik, deep house, tech house, techno, trance, edm, dj set, festival, club dance music",
            "deep house techno edm",
        ),
        GenrePrototypePassage(
            MusicGenre.ElectronicDance,
            "Phonk & Synthwave",
            "passage: phonk, drift phonk, synthwave, retrowave, darkwave, 80s neon electronic, gece araba hız elektronik",
            "phonk synthwave darkwave",
        ),
        GenrePrototypePassage(
            MusicGenre.LofiChill,
            "Lo-Fi & Chill",
            "passage: lo-fi beats, lofi hip hop, chillhop, chillout, yağmur sesi, ders çalışma beatleri, sakin rahatlatıcı lo-fi",
            "lofi chill beats",
        ),
        GenrePrototypePassage(
            MusicGenre.LofiChill,
            "Ambient & Meditasyon",
            "passage: ambient, drone, meditasyon müziği, uyku sesleri, doğa sesleri, spa, derin nefes, healing zen music",
            "ambient meditation sleep",
        ),
        GenrePrototypePassage(
            MusicGenre.AcousticIndie,
            "Akustik",
            "passage: akustik müzik, akustik gitar, unplugged, canlı akustik performans, sade yumuşak vokal, acoustic guitar",
            "akustik gitar unplugged",
        ),
        GenrePrototypePassage(
            MusicGenre.AcousticIndie,
            "Indie & Alternatif",
            "passage: indie, indie folk, dream pop, bedroom pop, alternatif, modern bağımsız şarkıcılar, indie alternative",
            "indie folk alternative",
        ),
        GenrePrototypePassage(
            MusicGenre.JazzBlues,
            "R&B & Soul",
            "passage: r&b, contemporary rnb, neo soul, smooth vocal, romantik gece, sensual groove, rnb soul",
            "rnb soul smooth",
        ),
        GenrePrototypePassage(
            MusicGenre.JazzBlues,
            "Jazz & Blues",
            "passage: caz, jazz, smooth jazz, blues, saksafon, trompet, gece kulübü, doğaçlama, lounge jazz blues",
            "jazz blues saxophone",
        ),
        GenrePrototypePassage(
            MusicGenre.ClassicalInstrumental,
            "Klasik & Piyano",
            "passage: klasik batı müziği, piyano solo, keman, çello, senfoni orkestrası, chopin, beethoven, ludovico einaudi, classical piano",
            "classical piano instrumental",
        ),
        GenrePrototypePassage(
            MusicGenre.ClassicalInstrumental,
            "Film & Oyun (OST)",
            "passage: film müziği, dizi müziği, oyun müziği, soundtrack, score, epik orkestra, hans zimmer, cinematic ost",
            "soundtrack epic cinematic ost",
        ),
        GenrePrototypePassage(
            MusicGenre.Pop,
            "Latin & Afrobeat",
            "passage: latin, reggaeton, salsa, bachata, afrobeats, amapiano, tropikal yaz dans ritmi, latin afrobeat",
            "reggaeton latin afrobeat",
        ),
        GenrePrototypePassage(
            MusicGenre.Pop,
            "K-Pop & J-Pop",
            "passage: k-pop, kore popu, j-pop, anime açılış şarkıları, idol dans pop, kpop jpop anime ost",
            "kpop jpop hits",
        ),
    )

    sealed class ModelState {
        data object NotDownloaded : ModelState()
        data class Downloading(
            val progress: Float,
            val downloadedMb: Float,
            val totalMb: Float,
            val fileLabel: String,
        ) : ModelState()
        data object Loading : ModelState()
        data object Ready : ModelState()
        data class Error(val message: String) : ModelState()
    }

    data class MoodScore(
        val mood: MoodArchetype,
        val score: Float,
    )

    data class GenreScore(
        val genre: MusicGenre,
        val displayNameTr: String,
        val score: Float,
        val searchTerm: String,
    )

    data class MoodNliAnalysis(
        val prompt: String,
        val moodScores: List<MoodScore>,
        val genreScores: List<GenreScore>,
        val searchQueries: List<String>,
        val inferenceMs: Long,
        val queryEmbedding: FloatArray? = null,
        val resolvedMeaning: String? = null,
    )

    private val _state = MutableStateFlow<ModelState>(ModelState.NotDownloaded)
    val state: StateFlow<ModelState> = _state.asStateFlow()

    private val loadMutex = Mutex()
    private val cancelFlag = AtomicBoolean(false)
    private val tdkCache = ConcurrentHashMap<String, String>()

    @Volatile
    private var ortEnv: OrtEnvironment? = null

    @Volatile
    private var ortSession: OrtSession? = null

    @Volatile
    private var tokenizer: XlmRobertaUnigramTokenizer? = null

    @Volatile
    private var cachedMoodVectors: List<FloatArray>? = null

    @Volatile
    private var cachedGenreVectors: List<FloatArray>? = null

    private val downloadClient by lazy {
        VpnResilientNetwork.configureForVpn(OkHttpClient.Builder())
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .build()
    }

    private val tdkClient by lazy {
        VpnResilientNetwork.configureForVpn(OkHttpClient.Builder())
            .connectTimeout(2500, TimeUnit.MILLISECONDS)
            .readTimeout(2500, TimeUnit.MILLISECONDS)
            .build()
    }

    private data class StemIdiomRule(
        val stemGroups: List<List<String>>,
        val meaning: String,
    )

    private val stemIdiomRules: List<StemIdiomRule> = listOf(
        // Joy & excitement
        StemIdiomRule(listOf(listOf("etek"), listOf("zil")), "çok sevinmek, neşeli, mutlu, coşkulu, eğlenceli parti sevinci"),
        StemIdiomRule(listOf(listOf("agz", "agiz"), listOf("kulak")), "çok sevinmek, mutluluktan havalara uçmak, neşeli keyifli"),
        StemIdiomRule(listOf(listOf("hava"), listOf("uc")), "aşırı sevinç, mutluluk, kutlama, coşku dolu neşeli his"),
        StemIdiomRule(listOf(listOf("dunya"), listOf("benim")), "çok mutlu olmak, sevinçten uçmak, coşkulu pozitif ruh hali"),
        StemIdiomRule(listOf(listOf("ic"), listOf("sigm")), "heyecandan ve mutluluktan yerinde duramamak, coşku ve neşe"),
        StemIdiomRule(listOf(listOf("dort"), listOf("kose")), "keyfi çok yerinde olmak, çok mutlu ve rahat hissetmek"),
        // Sadness & heartbreak (catches "içim kan ağlıyor", "içi kan ağladı", "canım sıkılıyor", etc.)
        StemIdiomRule(listOf(listOf("ic"), listOf("kan"), listOf("agl")), "çok büyük üzüntü duymak, hüzünlü, kederli, efkarlı, dertli"),
        StemIdiomRule(listOf(listOf("yureg", "yurek", "kalb", "kalp", "gonul", "gonl"), listOf("yan", "parcala", "kir", "sizla", "aci", "kan")), "aşk acısı, ayrılık, kırık kalp, derin hüzün ve keder"),
        StemIdiomRule(listOf(listOf("ciger"), listOf("sok", "yan")), "aşırı üzüntü, ağlamak, ayrılık acısı, hüzünlü efkar"),
        StemIdiomRule(listOf(listOf("dunya"), listOf("bas", "yikil", "karar")), "hayal kırıklığı, yıkım, derin üzüntü ve hüzün"),
        StemIdiomRule(listOf(listOf("bogaz"), listOf("dugum")), "ağlayacak kadar hüzünlü, duygusal ve özlem dolu his"),
        StemIdiomRule(listOf(listOf("kara"), listOf("dusun")), "endişeli, karamsar, dertli, efkarlı, üzgün ruh hali"),
        StemIdiomRule(listOf(listOf("ic", "can", "gonul", "gonl", "ruhum"), listOf("daral", "sikk", "sikil", "bunal", "karar", "agla")), "sıkıntılı, bunalmış, hüzünlü, efkarlı ve huzursuz hissetmek"),
        StemIdiomRule(listOf(listOf("goz"), listOf("yas", "dol", "agl")), "ağlamak, duygusal hüzün, keder ve ayrılık acısı"),
        StemIdiomRule(listOf(listOf("paramparca")), "kırık kalp, ayrılık acısı, dağılmış, hüzünlü ve melankolik"),
        // Anger & frustration
        StemIdiomRule(listOf(listOf("tepe"), listOf("at", "cik")), "çok sinirlenmek, öfkelenmek, agresif ve gergin hissetmek"),
        StemIdiomRule(listOf(listOf("burn", "burun"), listOf("sol")), "çok öfkeli ve kızgın olmak, sinirli agresif ruh hali"),
        StemIdiomRule(listOf(listOf("kan"), listOf("beyn", "beyin")), "aşırı öfke, sinir krizi, agresif ve asi his"),
        StemIdiomRule(listOf(listOf("cile"), listOf("cik")), "sabırsızlanıp çok öfkelenmek, kızgınlık ve sinir"),
        StemIdiomRule(listOf(listOf("kafa"), listOf("at", "bozul")), "sinirlenmek, öfkeli, sert, agresif ve stresli"),
        StemIdiomRule(listOf(listOf("deli", "goz"), listOf("don")), "çok öfkelenmek, sert, agresif ve yüksek tansiyon"),
        // Romance & love
        StemIdiomRule(listOf(listOf("ayak"), listOf("yerden", "kesil")), "aşık olmak, çok mutlu ve romantik heyecan hissetmek"),
        StemIdiomRule(listOf(listOf("kelebek"), listOf("uc")), "aşık olmak, romantik heyecan, sevgi ve mutluluk"),
        StemIdiomRule(listOf(listOf("kalb", "kalp"), listOf("kut", "carp")), "aşk heyecanı, romantik tutku veya kalp çarpıntısı"),
        StemIdiomRule(listOf(listOf("sirilsiklam", "gonul", "gonl"), listOf("asik", "kaptir", "sev")), "derin aşk, romantik tutku, sevgiliye yoğun sevgi"),
        // Exhaustion & sleep
        StemIdiomRule(listOf(listOf("pil", "sarj"), listOf("bit")), "çok yorgun olmak, bitkinlik, dinlenme ve uyku ihtiyacı"),
        StemIdiomRule(listOf(listOf("goz"), listOf("kapan")), "uykusu gelmek, gece dinlenmesi, sakin uyku modu"),
        StemIdiomRule(listOf(listOf("kafa", "bas", "beyin", "beyn"), listOf("kazan", "yan", "dolu", "sis")), "zihinsel yorgunluk, kafa dinleme, sakinleşme ve chill"),
        StemIdiomRule(listOf(listOf("kabug", "kabuk"), listOf("cekil")), "yalnız kalmak istemek, sakin, içe dönük, akustik dinginlik"),
        // Party & nightlife
        StemIdiomRule(listOf(listOf("kurt"), listOf("dok")), "doyasıya dans etmek, parti, eğlence ve hareketli kutlama"),
        StemIdiomRule(listOf(listOf("gobek"), listOf("at")), "oynamak, eğlenmek, neşeli kutlama ve dans partisi"),
        StemIdiomRule(listOf(listOf("sabaha kadar")), "gece boyu parti, dans, kulüp eğlencesi, yüksek enerji"),
        // Nostalgia
        StemIdiomRule(listOf(listOf("eski", "mazi", "hey gidi"), listOf("defter", "dal", "gun")), "geçmiş günlere nostalji, 80ler 90lar anıları ve özlem"),
        // Motivation & flow
        StemIdiomRule(listOf(listOf("gaza"), listOf("gel")), "yüksek motivasyon, spor antrenman enerjisi, adrenalin"),
        StemIdiomRule(listOf(listOf("canavar", "beast"), listOf("mod")), "maksimum motivasyon, sert spor antrenmanı, güç ve adrenalin"),
        StemIdiomRule(listOf(listOf("ates gibiyim")), "enerjisi yüksek, motive, hızlı ve tempolu ruh hali"),
        StemIdiomRule(listOf(listOf("kafa"), listOf("dagit", "bosalt")), "rahatlamak, stresi atmak, yürüyüş, hafif chill akış"),
        StemIdiomRule(listOf(listOf("akis"), listOf("birak")), "rahat, sakin, huzurlu günlük yürüyüş ve chill akış"),
    )

    private val NEGATION_CUES = listOf(
        "degil", "yok", "kalmad", "kalmam", "istemiyor", "istemem",
        "olamiyor", "olmuyor", "yapamiyor", "gelmiyor", "uyuyamiyor",
        "odaklanamiyor", "edemiyor", "sevmiyor", "bitti"
    )

    private fun resolveNegatedEmotion(norm: String): String? {
        if (NEGATION_CUES.none { norm.contains(it) }) return null
        return when {
            listOf("mutlu", "neseli", "iyi", "keyif", "harika", "guzel", "sevinc", "huzur", "moral", "hos")
                .any { norm.contains(it) } ->
                "mutsuz, üzgün, keyifsiz, hüzünlü, efkarlı, duygusal, morali bozuk"
            listOf("enerji", "guc", "motivasyon", "heves", "istek", "takat", "halim", "canli")
                .any { norm.contains(it) } ->
                "yorgun, bitkin, enerjisiz, dinlenme, sakin chill ve uyku"
            listOf("uyku", "uyuy", "rahat", "sakinles").any { norm.contains(it) } ->
                "uykusuzluk, gece sakinleştirici uyku, ambient ve rahatlama müziği"
            listOf("odak", "konsantr", "calis").any { norm.contains(it) } ->
                "odaklanma ve ders çalışma için sözsüz sakin lo-fi ve enstrümantal müzik"
            listOf("uzgun", "huzun", "mutsuz", "efkar", "sinir", "ofke", "dert", "agla", "depres", "kotu")
                .any { norm.contains(it) } ->
                "neşeli, mutlu, pozitif, enerjik ve keyifli müzik"
            listOf("sakin", "yavas", "slow", "sessiz").any { norm.contains(it) } ->
                "yüksek enerjili, hareketli, tempolu parti ve dans müziği"
            else -> null
        }
    }

    private suspend fun resolveMetaphorOrTdkMeaning(rawPrompt: String): String? {
        val norm = normalizeTr(rawPrompt).trim()

        // Stage 1: Turkish negation polarity ("mutlu değilim", "keyfim yok", "enerjim kalmadı")
        resolveNegatedEmotion(norm)?.let { return it }

        // Stage 2: Stem-aware conjugated Turkish idioms & metaphors ("içim kan ağlıyor", "eteklerim zil çaldı")
        for (rule in stemIdiomRules) {
            if (rule.stemGroups.all { group -> group.any { stem -> norm.contains(stem) } }) {
                return rule.meaning
            }
        }

        // Stage 3: Live TDK dictionary API (tries raw phrase + infinitive lemma fallback)
        val rawLower = rawPrompt.trim().lowercase(Locale.forLanguageTag("tr-TR"))
        if (rawLower.length < 3 || rawLower.length > 60) return null

        queryTdkOnce(rawLower)?.let { return it }

        val infinitiveCandidate = deriveTurkishInfinitiveCandidate(rawLower)
        if (infinitiveCandidate != null && infinitiveCandidate != rawLower) {
            return queryTdkOnce(infinitiveCandidate)
        }
        return null
    }

    private fun deriveTurkishInfinitiveCandidate(phrase: String): String? {
        val words = phrase.split(Regex("\\s+")).filter { it.isNotBlank() }
        if (words.isEmpty()) return null
        val last = words.last()
        val stem = when {
            last.endsWith("ıyorum") -> last.removeSuffix("ıyorum")
            last.endsWith("iyorum") -> last.removeSuffix("iyorum")
            last.endsWith("uyorum") -> last.removeSuffix("uyorum")
            last.endsWith("üyorum") -> last.removeSuffix("üyorum")
            last.endsWith("ıyor") -> last.removeSuffix("ıyor")
            last.endsWith("iyor") -> last.removeSuffix("iyor")
            last.endsWith("uyor") -> last.removeSuffix("uyor")
            last.endsWith("üyor") -> last.removeSuffix("üyor")
            last.endsWith("adım") || last.endsWith("edim") -> last.dropLast(3)
            last.endsWith("dı") || last.endsWith("di") || last.endsWith("du") || last.endsWith("dü") -> last.dropLast(2)
            last.endsWith("tı") || last.endsWith("ti") || last.endsWith("tu") || last.endsWith("tü") -> last.dropLast(2)
            else -> return null
        }
        if (stem.length < 2) return null
        val backVowel = stem.lastOrNull { it in "aıoueiöü" }?.let { it in "aıou" } ?: true
        val inf = stem + if (backVowel) "mak" else "mek"
        val prefix = words.dropLast(1)
        return (prefix + inf).joinToString(" ")
    }

    private suspend fun queryTdkOnce(lookupKey: String): String? {
        tdkCache[lookupKey]?.let { cached ->
            return cached.ifEmpty { null }
        }
        return withContext(Dispatchers.IO) {
            runCatching {
                val url = "https://sozluk.gov.tr/gts?ara=" + URLEncoder.encode(lookupKey, "UTF-8")
                val req = Request.Builder()
                    .url(url)
                    .header("User-Agent", "Mozilla/5.0")
                    .build()
                tdkClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) {
                        tdkCache[lookupKey] = ""
                        return@runCatching null
                    }
                    val bodyText = resp.body?.string()?.trim().orEmpty()
                    if (!bodyText.startsWith("[")) {
                        tdkCache[lookupKey] = ""
                        return@runCatching null
                    }
                    val arr = JSONArray(bodyText)
                    if (arr.length() == 0) {
                        tdkCache[lookupKey] = ""
                        return@runCatching null
                    }
                    val meaningsArr = arr.getJSONObject(0).optJSONArray("anlamlarListe")
                    if (meaningsArr == null || meaningsArr.length() == 0) {
                        tdkCache[lookupKey] = ""
                        return@runCatching null
                    }
                    val figurative = mutableListOf<String>()
                    val general = mutableListOf<String>()
                    for (i in 0 until meaningsArr.length()) {
                        val obj = meaningsArr.optJSONObject(i) ?: continue
                        val text = obj.optString("anlam").trim()
                        if (text.isBlank()) continue
                        val tags = obj.optJSONArray("ozelliklerListe")?.toString()?.lowercase(Locale.US).orEmpty()
                        if (tags.contains("mecaz")) {
                            figurative.add(text)
                        } else {
                            general.add(text)
                        }
                    }
                    val picked = (figurative.ifEmpty { general }).take(2).joinToString(", ").take(140)
                    tdkCache[lookupKey] = picked
                    picked.ifEmpty { null }
                }
            }.getOrNull()
        }
    }

    private fun modelDir(context: Context): File = File(context.filesDir, MODEL_DIR_NAME)
    private fun legacyModelDir(context: Context): File = File(context.filesDir, LEGACY_MODEL_DIR_NAME)
    private fun modelFile(context: Context): File = File(modelDir(context), MODEL_FILE_NAME)
    private fun tokenizerFile(context: Context): File = File(modelDir(context), TOKENIZER_FILE_NAME)

    private fun cleanupLegacyDir(context: Context) {
        val legacy = legacyModelDir(context)
        if (legacy.exists()) {
            runCatching { legacy.deleteRecursively() }
        }
    }

    fun isModelDownloaded(context: Context): Boolean {
        val m = modelFile(context)
        val t = tokenizerFile(context)
        return m.exists() && m.length() >= MIN_MODEL_BYTES && t.exists() && t.length() >= MIN_TOKENIZER_BYTES
    }

    fun refreshState(context: Context) {
        cleanupLegacyDir(context)
        val current = _state.value
        if (current is ModelState.Downloading || current is ModelState.Loading) return
        _state.value = if (isModelDownloaded(context)) ModelState.Ready else ModelState.NotDownloaded
    }

    fun cancelDownload() {
        cancelFlag.set(true)
    }

    suspend fun deleteModel(context: Context) = withContext(Dispatchers.IO) {
        cancelFlag.set(true)
        loadMutex.withLock {
            runCatching { ortSession?.close() }
            ortSession = null
            tokenizer = null
            cachedMoodVectors = null
            cachedGenreVectors = null
            modelDir(context).deleteRecursively()
            cleanupLegacyDir(context)
            _state.value = ModelState.NotDownloaded
        }
    }

    suspend fun downloadModel(context: Context): Boolean = withContext(Dispatchers.IO) {
        cleanupLegacyDir(context)
        if (isModelDownloaded(context)) {
            _state.value = ModelState.Ready
            return@withContext true
        }
        cancelFlag.set(false)
        val dir = modelDir(context).apply { mkdirs() }
        val tokTarget = tokenizerFile(context)
        val modTarget = modelFile(context)
        val tokPart = File(dir, "$TOKENIZER_FILE_NAME.part")
        val modPart = File(dir, "$MODEL_FILE_NAME.part")

        try {
            downloadSingleFile(
                url = TOKENIZER_URL,
                destPart = tokPart,
                destFinal = tokTarget,
                fileLabel = "Sözlük (17 MB)",
                baseWeight = 0f,
                weightSpan = 0.13f,
            )
            downloadSingleFile(
                url = MODEL_URL,
                destPart = modPart,
                destFinal = modTarget,
                fileLabel = "Multilingual-E5 (118 MB)",
                baseWeight = 0.13f,
                weightSpan = 0.87f,
            )
            _state.value = ModelState.Ready
            true
        } catch (ce: CancellationException) {
            tokPart.delete()
            modPart.delete()
            _state.value = ModelState.NotDownloaded
            throw ce
        } catch (e: Exception) {
            tokPart.delete()
            modPart.delete()
            if (cancelFlag.get()) {
                _state.value = ModelState.NotDownloaded
            } else {
                _state.value = ModelState.Error(e.message ?: "Model indirilemedi")
            }
            false
        }
    }

    private fun downloadSingleFile(
        url: String,
        destPart: File,
        destFinal: File,
        fileLabel: String,
        baseWeight: Float,
        weightSpan: Float,
    ) {
        if (destFinal.exists() && destFinal.length() > 1024L * 1024L) return
        val req = Request.Builder().url(url).build()
        downloadClient.newCall(req).execute().use { resp ->
            check(resp.isSuccessful) { "HTTP ${resp.code}" }
            val body = resp.body ?: error("Boş yanıt")
            val contentLen = body.contentLength().coerceAtLeast(1L)
            val totalMb = contentLen / (1024f * 1024f)
            var readTotal = 0L
            val buffer = ByteArray(32 * 1024)
            body.byteStream().use { input ->
                FileOutputStream(destPart).use { output ->
                    while (true) {
                        if (cancelFlag.get()) error("İptal edildi")
                        val read = input.read(buffer)
                        if (read <= 0) break
                        output.write(buffer, 0, read)
                        readTotal += read
                        val frac = (readTotal.toFloat() / contentLen.toFloat()).coerceIn(0f, 1f)
                        _state.value = ModelState.Downloading(
                            progress = (baseWeight + frac * weightSpan).coerceIn(0f, 0.99f),
                            downloadedMb = readTotal / (1024f * 1024f),
                            totalMb = totalMb,
                            fileLabel = fileLabel,
                        )
                    }
                    output.fd.sync()
                }
            }
            if (destFinal.exists()) destFinal.delete()
            check(destPart.renameTo(destFinal)) { "Dosya kaydedilemedi: ${destFinal.name}" }
        }
    }

    private suspend fun ensureLoaded(
        context: Context,
    ): LoadedBundle? {
        val s1 = ortSession
        val t1 = tokenizer
        val m1 = cachedMoodVectors
        val g1 = cachedGenreVectors
        if (s1 != null && t1 != null && m1 != null && g1 != null &&
            m1.size == MoodArchetype.entries.size && g1.size == genrePrototypes.size
        ) {
            return LoadedBundle(s1, t1, m1, g1)
        }
        if (!isModelDownloaded(context)) {
            _state.value = ModelState.NotDownloaded
            return null
        }
        return loadMutex.withLock {
            val s2 = ortSession
            val t2 = tokenizer
            val m2 = cachedMoodVectors
            val g2 = cachedGenreVectors
            if (s2 != null && t2 != null && m2 != null && g2 != null &&
                m2.size == MoodArchetype.entries.size && g2.size == genrePrototypes.size
            ) {
                return@withLock LoadedBundle(s2, t2, m2, g2)
            }
            _state.value = ModelState.Loading
            withContext(Dispatchers.IO) {
                try {
                    val env = ortEnv ?: OrtEnvironment.getEnvironment().also { ortEnv = it }
                    val opts = OrtSession.SessionOptions().apply {
                        setIntraOpNumThreads(4)
                        setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
                    }
                    val tok = tokenizer ?: XlmRobertaUnigramTokenizer.loadFromFile(tokenizerFile(context))
                    val session = ortSession ?: env.createSession(modelFile(context).absolutePath, opts)

                    // Pre-compute normalized 384D embeddings in 16-item chunks to bound mobile peak RAM
                    val moodPassages = MoodArchetype.entries.map { it.passageText }
                    val genrePassages = genrePrototypes.map { it.passageText }
                    val allPassages = moodPassages + genrePassages
                    val allVectors = ArrayList<FloatArray>(allPassages.size)
                    allPassages.chunked(16).forEach { chunk ->
                        allVectors += embedTexts(env, session, tok, chunk)
                    }
                    val moodVecs = allVectors.subList(0, moodPassages.size).toList()
                    val genreVecs = allVectors.subList(moodPassages.size, allVectors.size).toList()

                    tokenizer = tok
                    ortSession = session
                    cachedMoodVectors = moodVecs
                    cachedGenreVectors = genreVecs
                    _state.value = ModelState.Ready
                    LoadedBundle(session, tok, moodVecs, genreVecs)
                } catch (ce: CancellationException) {
                    throw ce
                } catch (e: Exception) {
                    _state.value = ModelState.Error(e.message ?: "Model yüklenemedi")
                    null
                }
            }
        }
    }

    private data class LoadedBundle(
        val session: OrtSession,
        val tokenizer: XlmRobertaUnigramTokenizer,
        val moodVectors: List<FloatArray>,
        val genreVectors: List<FloatArray>,
    )

    private fun embedTexts(
        env: OrtEnvironment,
        session: OrtSession,
        tok: XlmRobertaUnigramTokenizer,
        texts: List<String>,
    ): List<FloatArray> {
        val encoded = tok.encodeTextsBatch(texts, maxLength = 128)
        val shape = longArrayOf(encoded.batchSize.toLong(), encoded.seqLen.toLong())
        val tensorsToClose = ArrayList<OnnxTensor>(3)
        try {
            val inputMap = HashMap<String, OnnxTensor>(3)
            val inputNames = session.inputNames
            if ("input_ids" in inputNames) {
                val t = OnnxTensor.createTensor(env, LongBuffer.wrap(encoded.inputIds), shape)
                tensorsToClose.add(t)
                inputMap["input_ids"] = t
            }
            if ("attention_mask" in inputNames) {
                val t = OnnxTensor.createTensor(env, LongBuffer.wrap(encoded.attentionMask), shape)
                tensorsToClose.add(t)
                inputMap["attention_mask"] = t
            }
            if ("token_type_ids" in inputNames) {
                val zeros = LongArray(encoded.inputIds.size)
                val t = OnnxTensor.createTensor(env, LongBuffer.wrap(zeros), shape)
                tensorsToClose.add(t)
                inputMap["token_type_ids"] = t
            }

            return session.run(inputMap).use { result ->
                @Suppress("UNCHECKED_CAST")
                val hidden = result[0].value as Array<Array<FloatArray>>
                List(encoded.batchSize) { b ->
                    val tokenSeq = hidden[b]
                    val dim = tokenSeq[0].size
                    val pooled = FloatArray(dim)
                    var count = 0
                    val rowOffset = b * encoded.seqLen
                    for (t in 0 until encoded.seqLen) {
                        if (encoded.attentionMask[rowOffset + t] == 1L) {
                            val vec = tokenSeq[t]
                            for (d in 0 until dim) {
                                pooled[d] += vec[d]
                            }
                            count++
                        }
                    }
                    val denom = count.coerceAtLeast(1).toFloat()
                    var normSq = 0.0
                    for (d in 0 until dim) {
                        val v = pooled[d] / denom
                        pooled[d] = v
                        normSq += v.toDouble() * v.toDouble()
                    }
                    val invNorm = (1.0 / sqrt(normSq.coerceAtLeast(1e-12))).toFloat()
                    for (d in 0 until dim) {
                        pooled[d] *= invNorm
                    }
                    pooled
                }
            }
        } finally {
            tensorsToClose.forEach { runCatching { it.close() } }
        }
    }

    /**
     * Evaluates arbitrary Turkish/English mood prompt via 384D E5 semantic cosine similarity
     * against 20 human scenarios + 22 music genres. Returns `null` if model is not downloaded.
     */
    suspend fun analyzeMoodPrompt(context: Context, rawPrompt: String): MoodNliAnalysis? {
        val cleanPrompt = rawPrompt.trim()
        if (cleanPrompt.length < 2) return null
        val bundle = ensureLoaded(context) ?: return null

        val resolvedMeaning = resolveMetaphorOrTdkMeaning(cleanPrompt)
        val embeddingQuery = if (!resolvedMeaning.isNullOrBlank()) {
            "query: $resolvedMeaning"
        } else {
            "query: $cleanPrompt"
        }

        return withContext(Dispatchers.Default) {
            val startNs = System.nanoTime()
            val env = ortEnv ?: OrtEnvironment.getEnvironment()
            val queryVec = embedTexts(env, bundle.session, bundle.tokenizer, listOf(embeddingQuery))
                .first()

            val moods = MoodArchetype.entries
            val rawMoodSims = FloatArray(moods.size) { idx -> dotProduct(queryVec, bundle.moodVectors[idx]) }
            val calibratedMood = calibrateCosineSimilarities(rawMoodSims)

            val moodScores = moods.mapIndexed { idx, mood ->
                MoodScore(mood = mood, score = calibratedMood[idx])
            }.sortedByDescending { it.score }

            val rawGenreSims = FloatArray(genrePrototypes.size) { idx ->
                dotProduct(queryVec, bundle.genreVectors[idx])
            }
            val calibratedGenres = calibrateCosineSimilarities(rawGenreSims)

            val genreScores = genrePrototypes.mapIndexed { idx, gp ->
                GenreScore(
                    genre = gp.genre,
                    displayNameTr = gp.displayNameTr,
                    score = calibratedGenres[idx],
                    searchTerm = gp.searchTerm,
                )
            }.sortedByDescending { it.score }

            val topMood = moodScores.firstOrNull()
            val topGenre = genreScores.firstOrNull()
            val secondGenre = genreScores.getOrNull(1)

            val queries = LinkedHashSet<String>()
            if (resolvedMeaning.isNullOrBlank() && topGenre != null) {
                queries += "$cleanPrompt ${topGenre.searchTerm}".trim()
            }
            if (topGenre != null && topMood != null) {
                queries += "${topGenre.searchTerm} ${topMood.mood.searchDescriptors}".trim()
            }
            if (secondGenre != null && secondGenre.score >= 0.30f && topMood != null) {
                queries += "${secondGenre.searchTerm} ${topMood.mood.searchDescriptors}".trim()
            }
            if (resolvedMeaning.isNullOrBlank()) {
                queries += "$cleanPrompt müzik şarkılar"
            }

            val elapsedMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1L)
            MoodNliAnalysis(
                prompt = cleanPrompt,
                moodScores = moodScores,
                genreScores = genreScores,
                searchQueries = queries.take(3).toList(),
                inferenceMs = elapsedMs,
                queryEmbedding = queryVec,
                resolvedMeaning = resolvedMeaning,
            )
        }
    }

    /**
     * E5 cosine similarities live in a tight band (~0.72..0.89). Apply temperature-scaled softmax
     * contrast (`T = 0.022`) normalized relative to the best match so confident winners stand out
     * clearly across 20+ classes while unrelated candidates drop sharply.
     */
    private fun calibrateCosineSimilarities(rawSims: FloatArray): FloatArray {
        if (rawSims.isEmpty()) return rawSims
        val maxSim = rawSims.max()
        val temp = 0.022
        val exps = DoubleArray(rawSims.size) { i ->
            exp(((rawSims[i] - maxSim).toDouble()) / temp)
        }
        val sum = exps.sum().coerceAtLeast(1e-9)
        val topProb = (exps.max() / sum)
        val boost = (0.94 / topProb.coerceAtLeast(0.03)).coerceIn(1.0, 3.6)
        return FloatArray(rawSims.size) { i ->
            val p = (exps[i] / sum) * boost
            p.toFloat().coerceIn(0.05f, 0.96f)
        }
    }

    private fun dotProduct(a: FloatArray, b: FloatArray): Float {
        var sum = 0f
        val n = minOf(a.size, b.size)
        for (i in 0 until n) sum += a[i] * b[i]
        return sum
    }

    /**
     * Scores how well a candidate [Song] matches an evaluated [MoodNliAnalysis].
     */
    fun scoreSongForAnalysis(song: Song, analysis: MoodNliAnalysis): Double {
        val prediction = GenreClassifierMlEngine.classifySong(song)
        val genreWeight = analysis.genreScores
            .filter { it.genre == prediction.genre }
            .maxOfOrNull { it.score }
            ?.toDouble()
            ?: 0.20

        var score = genreWeight * (0.65 + 0.35 * prediction.confidence.toDouble())

        val topMood = analysis.moodScores.firstOrNull()
        val preferredDur = topMood?.mood?.preferredDurationMs
        if (preferredDur != null && song.duration > 0L) {
            score += if (song.duration in preferredDur) 0.14 else 0.02
        }

        val normPromptTokens = normalizeTr(analysis.prompt)
            .split(NON_ALNUM_REGEX)
            .filter { it.length >= 3 }
        if (normPromptTokens.isNotEmpty()) {
            val hay = normalizeTr("${song.title} ${song.artist} ${song.album}")
            var matches = 0
            for (token in normPromptTokens) {
                if (hay.contains(token)) matches++
            }
            if (matches > 0) {
                score += (matches.toDouble() / normPromptTokens.size.toDouble()) * 0.45
            }
        }
        return score
    }

    private fun normalizeTr(input: String): String {
        return input.lowercase(Locale.forLanguageTag("tr-TR"))
            .replace('ç', 'c')
            .replace('ğ', 'g')
            .replace('ı', 'i')
            .replace('ö', 'o')
            .replace('ş', 's')
            .replace('ü', 'u')
    }

    private val NON_ALNUM_REGEX = Regex("[^a-z0-9]+")
}
