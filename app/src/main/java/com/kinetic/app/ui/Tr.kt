package com.kinetic.app.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** In-app translations. Anything without an entry is shown in English. */
object Tr {
    var code by mutableStateOf("en")

    private val keys = listOf("Settings", "Appearance", "Accent color", "Interface size", "Language", "Playback",
        "Loop playback", "Backup", "Account", "Performance", "About", "Compositions")

    // code|native name|one value per key, in order
    private val table = """
en|English|Settings|Appearance|Accent color|Interface size|Language|Playback|Loop playback|Backup|Account|Performance|About|Compositions
es|Español|Ajustes|Apariencia|Color de acento|Tamaño de interfaz|Idioma|Reproducción|Repetir en bucle|Copia de seguridad|Cuenta|Rendimiento|Acerca de|Composiciones
fr|Français|Réglages|Apparence|Couleur d’accent|Taille de l’interface|Langue|Lecture|Lecture en boucle|Sauvegarde|Compte|Performances|À propos|Compositions
de|Deutsch|Einstellungen|Darstellung|Akzentfarbe|Oberflächengröße|Sprache|Wiedergabe|Endlosschleife|Sicherung|Konto|Leistung|Info|Kompositionen
it|Italiano|Impostazioni|Aspetto|Colore in evidenza|Dimensione interfaccia|Lingua|Riproduzione|Ripeti in loop|Backup|Account|Prestazioni|Informazioni|Composizioni
pt|Português|Configurações|Aparência|Cor de destaque|Tamanho da interface|Idioma|Reprodução|Reprodução em loop|Backup|Conta|Desempenho|Sobre|Composições
nl|Nederlands|Instellingen|Weergave|Accentkleur|Interfacegrootte|Taal|Afspelen|Herhaald afspelen|Back-up|Account|Prestaties|Over|Composities
sv|Svenska|Inställningar|Utseende|Accentfärg|Gränssnittsstorlek|Språk|Uppspelning|Loopa uppspelning|Säkerhetskopia|Konto|Prestanda|Om|Kompositioner
no|Norsk|Innstillinger|Utseende|Uthevingsfarge|Grensesnittstørrelse|Språk|Avspilling|Gjenta avspilling|Sikkerhetskopi|Konto|Ytelse|Om|Komposisjoner
da|Dansk|Indstillinger|Udseende|Accentfarve|Størrelse på brugerflade|Sprog|Afspilning|Gentag afspilning|Sikkerhedskopi|Konto|Ydeevne|Om|Kompositioner
fi|Suomi|Asetukset|Ulkoasu|Korostusväri|Käyttöliittymän koko|Kieli|Toisto|Toista silmukassa|Varmuuskopio|Tili|Suorituskyky|Tietoja|Sommitelmat
pl|Polski|Ustawienia|Wygląd|Kolor akcentu|Rozmiar interfejsu|Język|Odtwarzanie|Odtwarzaj w pętli|Kopia zapasowa|Konto|Wydajność|Informacje|Kompozycje
cs|Čeština|Nastavení|Vzhled|Barva zvýraznění|Velikost rozhraní|Jazyk|Přehrávání|Přehrávat ve smyčce|Záloha|Účet|Výkon|O aplikaci|Kompozice
ro|Română|Setări|Aspect|Culoare de accent|Dimensiune interfață|Limbă|Redare|Redare în buclă|Copie de rezervă|Cont|Performanță|Despre|Compoziții
hu|Magyar|Beállítások|Megjelenés|Kiemelőszín|Felület mérete|Nyelv|Lejátszás|Ismételt lejátszás|Biztonsági mentés|Fiók|Teljesítmény|Névjegy|Kompozíciók
el|Ελληνικά|Ρυθμίσεις|Εμφάνιση|Χρώμα έμφασης|Μέγεθος διεπαφής|Γλώσσα|Αναπαραγωγή|Επανάληψη|Αντίγραφο ασφαλείας|Λογαριασμός|Απόδοση|Σχετικά|Συνθέσεις
tr|Türkçe|Ayarlar|Görünüm|Vurgu rengi|Arayüz boyutu|Dil|Oynatma|Döngüde oynat|Yedekleme|Hesap|Performans|Hakkında|Kompozisyonlar
ru|Русский|Настройки|Оформление|Цвет акцента|Размер интерфейса|Язык|Воспроизведение|Повтор по кругу|Резервная копия|Аккаунт|Производительность|О приложении|Композиции
uk|Українська|Налаштування|Вигляд|Колір акценту|Розмір інтерфейсу|Мова|Відтворення|Повторювати по колу|Резервна копія|Обліковий запис|Продуктивність|Про застосунок|Композиції
ar|العربية|الإعدادات|المظهر|لون التمييز|حجم الواجهة|اللغة|التشغيل|تشغيل متكرر|النسخ الاحتياطي|الحساب|الأداء|حول|التراكيب
he|עברית|הגדרות|מראה|צבע הדגשה|גודל הממשק|שפה|ניגון|ניגון בלולאה|גיבוי|חשבון|ביצועים|אודות|קומפוזיציות
fa|فارسی|تنظیمات|ظاهر|رنگ تأکیدی|اندازه رابط|زبان|پخش|پخش تکراری|پشتیبان‌گیری|حساب|عملکرد|درباره|ترکیب‌ها
hi|हिन्दी|सेटिंग्स|दिखावट|एक्सेंट रंग|इंटरफ़ेस आकार|भाषा|प्लेबैक|लूप में चलाएँ|बैकअप|खाता|प्रदर्शन|जानकारी|कंपोज़िशन
bn|বাংলা|সেটিংস|চেহারা|অ্যাকসেন্ট রং|ইন্টারফেসের আকার|ভাষা|প্লেব্যাক|লুপে চালান|ব্যাকআপ|অ্যাকাউন্ট|পারফরম্যান্স|সম্পর্কে|কম্পোজিশন
ur|اردو|ترتیبات|ظاہری شکل|نمایاں رنگ|انٹرفیس کا سائز|زبان|پلے بیک|بار بار چلائیں|بیک اپ|اکاؤنٹ|کارکردگی|تعارف|کمپوزیشنز
id|Bahasa Indonesia|Pengaturan|Tampilan|Warna aksen|Ukuran antarmuka|Bahasa|Pemutaran|Putar berulang|Cadangan|Akun|Performa|Tentang|Komposisi
vi|Tiếng Việt|Cài đặt|Giao diện|Màu nhấn|Kích thước giao diện|Ngôn ngữ|Phát lại|Phát lặp lại|Sao lưu|Tài khoản|Hiệu năng|Giới thiệu|Bố cục
th|ไทย|การตั้งค่า|ลักษณะ|สีเน้น|ขนาดอินเทอร์เฟซ|ภาษา|การเล่น|เล่นวนซ้ำ|สำรองข้อมูล|บัญชี|ประสิทธิภาพ|เกี่ยวกับ|องค์ประกอบ
zh|中文|设置|外观|强调色|界面大小|语言|播放|循环播放|备份|账户|性能|关于|合成
ja|日本語|設定|外観|アクセントカラー|表示サイズ|言語|再生|ループ再生|バックアップ|アカウント|パフォーマンス|情報|コンポジション
ko|한국어|설정|화면 스타일|강조 색상|인터페이스 크기|언어|재생|반복 재생|백업|계정|성능|정보|컴포지션
""".trim().lines().map { it.split("|") }

    val languages: List<Pair<String, String>> = table.map { it[0] to it[1] }

    fun name(): String = languages.firstOrNull { it.first == code }?.second ?: "English"

    operator fun invoke(text: String): String {
        val key = keys.indexOf(text)
        if (key < 0) return text
        return table.firstOrNull { it[0] == code }?.getOrNull(key + 2) ?: text
    }
}
