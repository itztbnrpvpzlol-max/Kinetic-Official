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

    /** Screen labels for the most used languages; other languages show these in English. */
    private val labelKeys = """Cancel|Close|OK|Back|Save|Delete|Duplicate|Rename|Export|Community|Tools|Profile|Edit profile|Username|Email|New password|Current password|Repeat new password|Save changes|Hide profile badges|Sign out other devices|Logout|Reduce motion|Background|Effect quality|Properties|Effects|Speed|Volume|Blending|Extract audio|Animate|Edit|Text|Shape|Camera|Audio|Color|Opacity|Fill Canvas|Fit to Canvas|Flip Horizontal|Flip Vertical|Label color|Back up projects|Restore a backup|Add Effect|Create|Send|Select media|Exporting|Delete composition""".split("|")
    private val labels: Map<String, List<String>> = """
es|Cancelar|Cerrar|Aceptar|Atrás|Guardar|Eliminar|Duplicar|Renombrar|Exportar|Comunidad|Herramientas|Perfil|Editar perfil|Usuario|Correo|Nueva contraseña|Contraseña actual|Repite la contraseña|Guardar cambios|Ocultar insignias|Cerrar otras sesiones|Cerrar sesión|Reducir movimiento|Fondo|Calidad de efectos|Propiedades|Efectos|Velocidad|Volumen|Fusión|Extraer audio|Animar|Editar|Texto|Forma|Cámara|Audio|Color|Opacidad|Rellenar lienzo|Ajustar al lienzo|Voltear horizontal|Voltear vertical|Color de etiqueta|Respaldar proyectos|Restaurar copia|Añadir efecto|Crear|Enviar|Elegir medios|Exportando|Eliminar composición
fr|Annuler|Fermer|OK|Retour|Enregistrer|Supprimer|Dupliquer|Renommer|Exporter|Communauté|Outils|Profil|Modifier le profil|Nom d’utilisateur|E-mail|Nouveau mot de passe|Mot de passe actuel|Répétez le mot de passe|Enregistrer|Masquer les badges|Déconnecter les autres|Déconnexion|Réduire les animations|Arrière-plan|Qualité des effets|Propriétés|Effets|Vitesse|Volume|Fusion|Extraire l’audio|Animer|Modifier|Texte|Forme|Caméra|Audio|Couleur|Opacité|Remplir la toile|Ajuster à la toile|Miroir horizontal|Miroir vertical|Couleur du libellé|Sauvegarder les projets|Restaurer|Ajouter un effet|Créer|Envoyer|Choisir un média|Exportation|Supprimer la composition
de|Abbrechen|Schließen|OK|Zurück|Speichern|Löschen|Duplizieren|Umbenennen|Exportieren|Community|Werkzeuge|Profil|Profil bearbeiten|Benutzername|E-Mail|Neues Passwort|Aktuelles Passwort|Passwort wiederholen|Änderungen speichern|Abzeichen ausblenden|Andere Geräte abmelden|Abmelden|Weniger Bewegung|Hintergrund|Effektqualität|Eigenschaften|Effekte|Tempo|Lautstärke|Mischmodus|Audio extrahieren|Animieren|Bearbeiten|Text|Form|Kamera|Audio|Farbe|Deckkraft|Fläche füllen|Einpassen|Horizontal spiegeln|Vertikal spiegeln|Labelfarbe|Projekte sichern|Sicherung laden|Effekt hinzufügen|Erstellen|Senden|Medien wählen|Export läuft|Komposition löschen
pt|Cancelar|Fechar|OK|Voltar|Salvar|Excluir|Duplicar|Renomear|Exportar|Comunidade|Ferramentas|Perfil|Editar perfil|Nome de usuário|E-mail|Nova senha|Senha atual|Repita a senha|Salvar alterações|Ocultar emblemas|Sair em outros aparelhos|Sair|Reduzir movimento|Fundo|Qualidade dos efeitos|Propriedades|Efeitos|Velocidade|Volume|Mesclagem|Extrair áudio|Animar|Editar|Texto|Forma|Câmera|Áudio|Cor|Opacidade|Preencher tela|Ajustar à tela|Inverter horizontal|Inverter vertical|Cor do rótulo|Fazer backup|Restaurar backup|Adicionar efeito|Criar|Enviar|Selecionar mídia|Exportando|Excluir composição
ru|Отмена|Закрыть|ОК|Назад|Сохранить|Удалить|Дублировать|Переименовать|Экспорт|Сообщество|Инструменты|Профиль|Изменить профиль|Имя пользователя|Эл. почта|Новый пароль|Текущий пароль|Повторите пароль|Сохранить изменения|Скрыть значки|Выйти на других устройствах|Выйти|Меньше анимации|Фон|Качество эффектов|Свойства|Эффекты|Скорость|Громкость|Наложение|Извлечь звук|Анимация|Изменить|Текст|Фигура|Камера|Аудио|Цвет|Непрозрачность|Заполнить холст|Вписать в холст|Отразить по горизонтали|Отразить по вертикали|Цвет метки|Резервировать проекты|Восстановить|Добавить эффект|Создать|Отправить|Выбрать файлы|Экспорт…|Удалить композицию
id|Batal|Tutup|OK|Kembali|Simpan|Hapus|Duplikat|Ganti nama|Ekspor|Komunitas|Alat|Profil|Edit profil|Nama pengguna|Email|Sandi baru|Sandi saat ini|Ulangi sandi|Simpan perubahan|Sembunyikan lencana|Keluar di perangkat lain|Keluar|Kurangi gerakan|Latar|Kualitas efek|Properti|Efek|Kecepatan|Volume|Campuran|Ekstrak audio|Animasi|Edit|Teks|Bentuk|Kamera|Audio|Warna|Opasitas|Isi kanvas|Sesuaikan|Balik horizontal|Balik vertikal|Warna label|Cadangkan proyek|Pulihkan cadangan|Tambah efek|Buat|Kirim|Pilih media|Mengekspor|Hapus komposisi
zh|取消|关闭|确定|返回|保存|删除|复制|重命名|导出|社区|工具|个人资料|编辑资料|用户名|邮箱|新密码|当前密码|确认新密码|保存更改|隐藏徽章|退出其他设备|退出登录|减弱动效|背景|效果质量|属性|效果|速度|音量|混合|提取音频|动画|编辑|文本|形状|相机|音频|颜色|不透明度|填满画布|适应画布|水平翻转|垂直翻转|标签颜色|备份项目|恢复备份|添加效果|创建|发送|选择媒体|正在导出|删除合成
ja|キャンセル|閉じる|OK|戻る|保存|削除|複製|名前を変更|書き出し|コミュニティ|ツール|プロフィール|プロフィールを編集|ユーザー名|メール|新しいパスワード|現在のパスワード|パスワードを再入力|変更を保存|バッジを非表示|他の端末をログアウト|ログアウト|視差を減らす|背景|エフェクト品質|プロパティ|エフェクト|速度|音量|合成モード|音声を抽出|アニメート|編集|テキスト|シェイプ|カメラ|オーディオ|色|不透明度|全面に表示|画面に合わせる|左右反転|上下反転|ラベル色|プロジェクトを保存|バックアップを復元|エフェクトを追加|作成|送信|メディアを選択|書き出し中|コンポジションを削除
ar|إلغاء|إغلاق|موافق|رجوع|حفظ|حذف|تكرار|إعادة تسمية|تصدير|المجتمع|الأدوات|الملف الشخصي|تعديل الملف|اسم المستخدم|البريد|كلمة مرور جديدة|كلمة المرور الحالية|أعد كتابة المرور|حفظ التغييرات|إخفاء الشارات|تسجيل خروج الأجهزة الأخرى|تسجيل الخروج|تقليل الحركة|الخلفية|جودة التأثيرات|الخصائص|التأثيرات|السرعة|الصوت|المزج|استخراج الصوت|تحريك|تعديل|نص|شكل|كاميرا|صوت|اللون|العتامة|ملء اللوحة|ملاءمة اللوحة|قلب أفقي|قلب رأسي|لون التسمية|نسخ المشاريع|استعادة نسخة|إضافة تأثير|إنشاء|إرسال|اختر الوسائط|جارٍ التصدير|حذف التركيب
hi|रद्द करें|बंद करें|ठीक है|वापस|सहेजें|हटाएँ|प्रतिलिपि|नाम बदलें|निर्यात|समुदाय|टूल|प्रोफ़ाइल|प्रोफ़ाइल बदलें|उपयोगकर्ता नाम|ईमेल|नया पासवर्ड|मौजूदा पासवर्ड|पासवर्ड दोहराएँ|बदलाव सहेजें|बैज छिपाएँ|अन्य डिवाइस से साइन आउट|लॉग आउट|गति कम करें|पृष्ठभूमि|इफ़ेक्ट गुणवत्ता|गुण|इफ़ेक्ट|गति|वॉल्यूम|ब्लेंडिंग|ऑडियो निकालें|एनिमेट|संपादित करें|टेक्स्ट|आकार|कैमरा|ऑडियो|रंग|अपारदर्शिता|कैनवास भरें|कैनवास में फ़िट|आड़ा पलटें|खड़ा पलटें|लेबल रंग|प्रोजेक्ट बैकअप|बैकअप लौटाएँ|इफ़ेक्ट जोड़ें|बनाएँ|भेजें|मीडिया चुनें|निर्यात जारी|कंपोज़िशन हटाएँ
""".trim().lines().map { it.split("|") }.associate { it.first() to it.drop(1) }

    val languages: List<Pair<String, String>> = table.map { it[0] to it[1] }

    fun name(): String = languages.firstOrNull { it.first == code }?.second ?: "English"

    operator fun invoke(text: String): String {
        val key = keys.indexOf(text)
        if (key < 0) {
            val label = labelKeys.indexOf(text)
            val hand = if (label < 0) null else labels[code]?.getOrNull(label)
            return hand ?: AutoTranslate.find(code, text) ?: text
        }
        return table.firstOrNull { it[0] == code }?.getOrNull(key + 2) ?: text

    }
}
