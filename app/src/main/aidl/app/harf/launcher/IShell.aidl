package app.harf.launcher;

import app.harf.launcher.ILight;
import app.harf.launcher.IPowerPress;
import app.harf.launcher.Net;
import app.harf.launcher.Paired;

interface IShell {
    /** الرقم محجوز في Shizuku لإنهاء العملية. */
    void destroy() = 16777114;
    Bundle picture(String packageName) = 1;
    oneway void store(in List<String> packageNames) = 2;
    void allowSettings(String packageName) = 3;
    oneway void speedUp(String packageName) = 4;
    /** ما يفعله النظام الآن مع زر التشغيل، أو null إن لم يُضبط. */
    String powerButton() = 5;
    /** [changed] غيّر حرف ما يفعله الزر، فإن اختفى حرف أُعيد إلى [was]. يعيد false إن تعذرت قراءة الزر. */
    boolean watchPower(IPowerPress listener, boolean changed, String was) = 6;
    oneway void sleep() = 7;
    void night(boolean on) = 8;
    /** [what] من واجهة النظام لا يعمل حتى يُطلب غيره أو يختفي [owner]، و0 يعيدها كلها. يعيد false إن رفض النظام. */
    boolean block(IBinder owner, int what) = 9;
    oneway void openShade() = 10;
    /** صورة التطبيق الظاهر كما هو الآن، بخلاف [picture] التي حُفظت حين تركته. */
    Bundle pictureNow(String packageName) = 12;
    /** أوقف حرف نوافذ النظام المنبثقة، فإن اختفى عادت. */
    void keepPopups(boolean taken) = 13;
    /** يخبر [listener] بإضاءة أعلى الشاشة [width]×[height] كلما تغيّرت، ولا يصل منها غير هذا الرقم. null يوقفه، وfalse إن لم يقدر الجوال. */
    boolean watchLight(ILight listener, int width, int height) = 11;
    /** [toggle] اسم في Toggle، وترجع false لما رفضه الجوال أو لا يعرفه. */
    boolean turn(String toggle, boolean on) = 20;
    /** أزرار لوحة الجوال كما يكتبها tilesIn. */
    List<String> tiles() = 21;
    /** ما يعمل من مفاتيح لا يقرأ حالها تطبيق عادي، بأسمائها في Toggle. */
    List<String> lit() = 22;
    /** يضغط زر تطبيق في لوحة الجوال. و[idle] يحتاج أن تُفتح لوحته لحظة. */
    boolean pressTile(String component, boolean idle) = 23;

    // 30 إلى 39: التطبيقات بالخلفية وقائمة الطاقة.
    /** يغلق التطبيق كما تغلقه شاشة النظام. false إن رفض الجوال. */
    boolean close(String packageName) = 30;
    oneway void turnOff(boolean restart) = 31;
    oneway void screenshot() = 32;

    /** يمنح حرف كل أذونات Part. */
    void setUp(String packageName) = 40;
    /** زر الرئيسية يفتح حرف. */
    void keepHome(String packageName) = 41;

    // 50 إلى 59: قائمتا الواي فاي والبلوتوث.
    /** ما حول الجوال من شبكات بترتيب عرضها، ومع [scan] يبدأ بحث تظهر نتيجته في المرة التالية. null إن رفض الجوال. */
    @nullable List<Net> nets(boolean scan) = 50;
    /** شبكة محفوظة برقمها، أو [key] و[ssid] لتُحفظ ويُتصل بها. true حين يقبل النظام الطلب، ونتيجته من nets. */
    boolean join(int id, String ssid, int security, @nullable String key) = 51;
    boolean forget(int id) = 52;
    /** يقطع الاتصال، ولا يعود الجوال إلى [ssid] وحده. */
    boolean leave(String ssid) = 53;
    /** الأجهزة المقترنة، والمتصلة أولًا. null إن رفض الجوال. */
    @nullable List<Paired> paired() = 54;
    /** يبدأ وصل جهاز مقترن أو فصله، ونتيجته من paired. */
    boolean link(String address, boolean on) = 55;

    // 60 إلى 69: تقرير حرف.
    /** ما يمنعه النظام الآن من واجهته فعلًا، بقيم block، أو -1 إن لم يُعرف. */
    int blocked() = 60;
    /** كيف جهّز أندرويد كود التطبيق، أو null إن لم يُعرف. */
    @nullable String compiled(String packageName) = 61;

    // 70 إلى 79: جيل شبكة الجوال.
    /** الأجيال التي اخترتَها لشريحة [sub] في إعدادات الجوال، أو -1 إن لم تُعرف. */
    long generations(int sub) = 70;
    boolean allow(int sub, long allowed) = 71;
    /** يسمح بـ[without] وحده ثواني ليبحث الجوال عن 4G، ثم يعيد [allowed] ولو اختفى حرف. true إن وجدها. */
    boolean seek(int sub, long allowed, long without) = 72;

    // 80 إلى 89: لوحة الصوت.
    /** يخبر النظام [relay] بدل لوحته كلما أراد إظهارها، وتعود له إن اختفى حرف أو انتهت الخدمة. يعيد لوحته، وهي [system] إن كان [relay] مكانها أصلًا، أو null إن لم يقدر الجوال. */
    @nullable IBinder takeVolume(IBinder relay, @nullable IBinder system) = 80;
    void giveVolume() = 81;
}
