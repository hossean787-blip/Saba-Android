package ir.saba.invoice.ui

import org.json.JSONObject
import java.net.HttpURLConnection
import java.io.ByteArrayOutputStream

/** Whitelisted public diagnostics: raw upstream text and secrets are never echoed. */
internal object SuraErrors {
    private val known=mapOf(
        "user_already_exists" to "این ایمیل قبلاً ثبت شده است؛ از صفحه ورود استفاده کنید.",
        "weak_password" to "رمز عبور شرایط امنیتی سرور را ندارد؛ رمز قوی‌تری انتخاب کنید.",
        "email_not_confirmed" to "ایمیل هنوز تأیید نشده است؛ صندوق ایمیل را بررسی کنید.",
        "legal_consent_required" to "نسخه جاری قوانین را بپذیرید؛ در صورت تداوم برنامه را به‌روز کنید.",
        "unauthorized" to "نشست ورود معتبر نیست؛ دوباره وارد حساب شوید.",
        "unverified_account" to "ایمیل حساب تأیید نشده است.",
        "integrity_required" to "این عملیات به تأیید اصالت نسخه رسمی نیاز دارد.",
        "integrity_rejected" to "مدرک اصالت درخواست تأیید نشد؛ عملیات مالی انجام نشد.",
        "challenge_invalid_or_used" to "چالش امنیتی معتبر نیست؛ همان درخواست را مجدداً بررسی کنید.",
        "integrity_unsupported" to "این دستگاه از حفاظت مالی سخت‌افزاری پشتیبانی نمی‌کند؛ با پشتیبانی تماس بگیرید.",
        "integrity_unavailable" to "نتیجه درخواست مالی نامشخص است؛ فقط همان درخواست را پیگیری کنید.",
        "integrity_pilot_only" to "مسیر مالی محافظت‌شده هنوز برای این حساب فعال نیست.",
        "rate_limited" to "محدودیت زمانی بررسی اصالت؛ حداقل ۳۰ ثانیه بعد همان درخواست را پیگیری کنید.",
        "forbidden" to "دسترسی کافی برای این عملیات ندارید.",
        "invalid_taxpayer" to "شناسه مؤدی معتبر نیست؛ مؤدی را دوباره انتخاب کنید.",
        "invalid_quantity" to "تعداد اعتبار خارج از محدوده مجاز است.",
        "invalid_transfer" to "مقدار یا مشخصات انتقال معتبر نیست.",
        "insufficient_credit" to "اعتبار کافی وجود ندارد.",
        "insufficient_balance" to "موجودی کافی نیست.",
        "insufficient_owner_credit" to "موجودی کیف‌پول مالک برای انتقال کافی نیست.",
        "insufficient_taxpayer_credit" to "اعتبار مؤدی برای صدور کافی نیست.",
        "balance_changed" to "موجودی تغییر کرده است؛ مجدداً استعلام بگیرید.",
        "invalid_receipt" to "شماره پیگیری، تاریخ یا فایل رسید معتبر نیست.",
        "invalid_image" to "تصویر رسید معتبر یا در محدوده حجم مجاز نیست.",
        "invalid_code" to "کد هدیه معتبر نیست.",
        "already_redeemed" to "هدیه قبلاً برای این حساب یا دستگاه دریافت شده است.",
        "invalid_device" to "شناسه دستگاه تأیید نشد.",
        "invalid_invoice_key" to "شناسه درخواست صورتحساب معتبر نیست.",
        "monthly_not_enabled" to "فروش اشتراک ماهانه فعال نیست.",
        "monthly_upgrade_required" to "برای خرید اشتراک ماهانه، برنامه را به نسخه جدید ارتقا دهید.",
        "no_monthly_credit" to "اشتراک فعال یا اعتبار ماهانه کافی نیست.",
        "card_not_enabled" to "فروش کارت‌به‌کارت فعال نیست.",
        "price_changed" to "قیمت تغییر کرده است؛ دوباره استعلام بگیرید.",
        "price_unavailable" to "تعرفه در سرور در دسترس نیست.",
        "invalid_total" to "مبلغ سفارش معتبر نیست.",
        "invalid_plan" to "نوع خرید یا تعداد اعتبار معتبر نیست.",
        "offer_unavailable" to "این طرح دیگر فعال نیست یا مشخصات آن تغییر کرده است؛ فهرست طرح‌ها را به‌روزرسانی کنید.",
        "not_found" to "رکورد یافت نشد یا به این حساب تعلق ندارد.",
        "state_conflict" to "وضعیت درخواست تغییر کرده است؛ اطلاعات را تازه کنید.",
        "duplicate_payment" to "پرداخت یا رسید قبلاً تأیید شده است؛ دوباره پرداخت نکنید.",
        "bank_confirmation_required" to "تطبیق مبلغ و شماره مرجع بانکی الزامی است.",
        "invalid_review" to "اطلاعات بررسی رسید معتبر نیست.",
        "idempotency_conflict" to "شناسه درخواست با اطلاعات دیگری استفاده شده است؛ همان درخواست را بررسی کنید.",
        "invalid_request" to "ساختار درخواست معتبر نیست.",
        "not_configured" to "تنظیمات سرویس روی سرور کامل نیست.",
        "service_unavailable" to "سرویس موقتاً در دسترس نیست.",
        "database_failed" to "عملیات پایگاه داده تأیید نشد.",
        "invalid_response" to "ساختار پاسخ سرور معتبر نیست.",
        "consume_unavailable" to "مصرف اعتبار تأیید نشد؛ همان درخواست را پیگیری کنید.",
        "balance_unavailable" to "استعلام موجودی تأیید نشد.",
        "redeem_failed" to "ثبت هدیه تأیید نشد؛ مانده را استعلام کنید.",
        "promo_configuration_error" to "تنظیمات هدیه ناقص است."
    )
    fun message(status:Int, code:String?=null):String {
        val safe=code?.takeIf{known.containsKey(it)}
        val text=safe?.let{known[it]} ?: when(status){
            400 -> "اطلاعات درخواست معتبر نیست؛ فرم را بررسی کنید."
            401 -> "نشست ورود معتبر نیست؛ دوباره وارد شوید."
            403 -> "دسترسی کافی برای این عملیات ندارید."
            404 -> "اطلاعات یا سرویس یافت نشد."
            409 -> "وضعیت درخواست تغییر کرده است؛ دوباره استعلام بگیرید."
            413 -> "حجم فایل یا درخواست بیش از حد مجاز است."
            422 -> "اطلاعات درخواست شرایط لازم را ندارد."
            408,504 -> "مهلت پاسخ سرور پایان یافت؛ نتیجه همان درخواست را بررسی کنید."
            429 -> "تعداد درخواست‌ها بیش از حد مجاز است؛ کمی بعد تلاش کنید."
            in 500..599 -> "اختلال موقت سرور؛ نتیجه درخواست را دوباره بررسی کنید."
            else -> "پاسخ سرویس قابل تأیید نیست؛ با پشتیبانی تماس بگیرید."
        }
        return text
    }
    fun readCode(c:HttpURLConnection):String?=runCatching {
        val raw=c.errorStream?.use{ input ->
            val out=ByteArrayOutputStream();val b=ByteArray(1024)
            while(true){val n=input.read(b);if(n<0)break;require(out.size()+n<=16384);out.write(b,0,n)}
            out.toString("UTF-8")
        }?:return@runCatching null
        JSONObject(raw).optString("error").takeIf{known.containsKey(it)}
    }.getOrNull()
    fun transport(e:Throwable):String? {
        if(e is kotlinx.coroutines.CancellationException)throw e
        if(e is SuraServiceException || e is CreditHttpException || e is ir.saba.invoice.auth.AuthGatewayException)return e.message
        return when(e){
            is java.net.UnknownHostException -> "نام سرور پیدا نشد؛ اتصال اینترنت را بررسی کنید."
            is java.net.SocketTimeoutException -> "پاسخ سرور در زمان مقرر نرسید؛ وضعیت همان درخواست را بررسی کنید و دوباره ارسال نکنید."
            is javax.net.ssl.SSLException -> "اتصال امن برقرار نشد؛ تاریخ و ساعت دستگاه و شبکه را بررسی کنید."
            is java.net.ConnectException -> "اتصال به سرور برقرار نشد؛ اینترنت را بررسی کنید."
            is java.io.FileNotFoundException -> "فایل پیدا نشد یا اجازه خواندن آن وجود ندارد."
            is SecurityException -> "اجازه لازم برای انجام این کار وجود ندارد."
            is android.database.sqlite.SQLiteFullException -> "فضای ذخیره‌سازی دستگاه کافی نیست؛ کمی فضا خالی کنید."
            is android.database.sqlite.SQLiteConstraintException -> "بعضی از اطلاعات با هم سازگار نیستند؛ اطلاعات فاکتور را بررسی کنید."
            is android.database.sqlite.SQLiteDatabaseCorruptException -> "اطلاعات ذخیره‌شده آسیب دیده است؛ برنامه را پاک نکنید و با پشتیبانی تماس بگیرید."
            is android.database.sqlite.SQLiteException -> "خواندن یا ذخیره اطلاعات روی دستگاه انجام نشد."
            is org.json.JSONException -> "ساختار اطلاعات دریافتی معتبر نیست؛ دوباره اطلاعات را دریافت کنید."
            is java.io.IOException -> "دریافت اطلاعات یا برقراری ارتباط ناموفق بود؛ شبکه را بررسی کنید."
            else -> null
        }
    }
    /** Convert authority diagnostics to Persian; protocol identifiers are never shown. */
    fun display(raw:String):String {
        val value=raw.trim().take(1800)
        if(value.isBlank()) return "علت خطا مشخص نشد؛ اطلاعات فاکتور را بررسی کنید."

        // Inquiry protocol states are not user-facing error messages.
        val protocol = value.uppercase(java.util.Locale.ROOT)
        if ("IN_PROGRESS" in protocol || "PENDING" in protocol && "packetType" in protocol) {
            return "درخواست صورتحساب در سامانه ثبت شده و نتیجه نهایی هنوز دریافت نشده است. برای جلوگیری از ارسال تکراری، فقط وضعیت همین درخواست را استعلام کنید."
        }
        if ("خطای منطقی دریافت نشد" in value || "LOGICAL ERROR NOT RECEIVED" in protocol) {
            return "سامانه هنوز علت دقیق خطا را اعلام نکرده است؛ وضعیت همین صورتحساب را دوباره استعلام کنید. تا مشخص‌شدن نتیجه، آن را مجدداً ارسال نکنید."
        }

        var cleaned=value
            .replace(Regex("\\s*\\[[A-Za-z0-9_-]{2,40}\\]")," ")
            .replace(Regex("\\b(?:E[0-9]{2,8}|HTTP[-_ ]?[0-9]{3}|NET-[A-Z-]+|TAX-[A-Z0-9_-]+|REF-[A-Z0-9_-]+)\\b",RegexOption.IGNORE_CASE)," ")
            .replace(Regex("\\b(?:GET_TOKEN|GET_SERVER_INFORMATION|INVOICE\\.V01(?:\\.FAST)?|INQUIRY_BY_UID)\\b",RegexOption.IGNORE_CASE)," ")
            .replace(Regex("\\b(?:packetType|requestId|trackingId|referenceNumber|status)\\s*[:=]\\s*[A-Za-z0-9._-]+",RegexOption.IGNORE_CASE)," ")
            .replace(Regex("\\b(?:IN_PROGRESS|PENDING|SUCCESS|FAILED|REJECTED|ACCEPTED)\\b",RegexOption.IGNORE_CASE)," ")
            .replace(Regex("\\s*[|;]+\\s*")," ")
            .replace(Regex("\\s+")," ").trim()
        val upper=cleaned.uppercase(java.util.Locale.ROOT)
        val rawUpper=value.uppercase(java.util.Locale.ROOT)
        if ("GET_TOKEN" in rawUpper) return "اتصال امن با سامانه برقرار نشد؛ اطلاعات اتصال مؤدی و اینترنت را بررسی کنید."
        if ("GET_SERVER_INFORMATION" in rawUpper) return "کلید رمزگذاری سامانه دریافت نشد؛ اتصال اینترنت و دسترسی مؤدی را بررسی کنید."
        fun hasField(vararg names:String):Boolean = names.any { name ->
            Regex("(?<![A-Z0-9_])"+Regex.escape(name)+"(?![A-Z0-9_])",RegexOption.IGNORE_CASE).containsMatchIn(upper)
        }
        when {
            hasField("SSTID","شناسه کالا","شناسه خدمت") -> return "شناسه کالا یا خدمت معتبر نیست؛ شناسه ثبت‌شده برای همان کالا را بررسی کنید."
            hasField("BID","TINB","BUYER","خریدار","شناسه ملی خریدار") -> return "مشخصات هویتی خریدار معتبر نیست؛ شناسه ملی یا اقتصادی خریدار را بررسی کنید."
            hasField("TINS","SELLER","فروشنده") -> return "مشخصات هویتی فروشنده یا مؤدی معتبر نیست؛ اطلاعات مؤدی را بررسی کنید."
            hasField("MU","UNIT","واحد سنجش") -> return "واحد سنجش یکی از کالاها معتبر نیست؛ واحد هر ردیف را اصلاح کنید."
            hasField("AM","QUANTITY","مقدار کالا","تعداد") -> return "تعداد یا مقدار یکی از اقلام معتبر نیست؛ مقدار ردیف‌ها را بررسی کنید."
            hasField("FEE","PRICE","مبلغ واحد","قیمت") -> return "قیمت واحد یکی از اقلام معتبر نیست؛ مبلغ ردیف را بررسی کنید."
            hasField("VRA","VAT","مالیات") -> return "نرخ یا مبلغ مالیات با اطلاعات صورتحساب مطابقت ندارد؛ نرخ مالیات اقلام را بررسی کنید."
            hasField("TBILL","TOTAL","جمع کل") -> return "جمع کل صورتحساب با مجموع اقلام و مالیات مطابقت ندارد؛ محاسبات فاکتور را بررسی کنید."
            hasField("INDATIM","DATE","تاریخ صدور","زمان صدور") -> return "تاریخ یا زمان صدور صورتحساب معتبر نیست؛ تاریخ و ساعت را اصلاح کنید."
            hasField("IRTAXID","REFERENCE","شماره مرجع") -> return "شماره مالیاتی صورتحساب مرجع معتبر نیست؛ فاکتور مرجع را بررسی کنید."
            hasField("TAXID","شماره مالیاتی") -> return "شماره مالیاتی صورتحساب معتبر نیست؛ اطلاعات صدور را بررسی کنید."
            hasField("SETM","SETTLEMENT","روش تسویه") -> return "روش تسویه یا سهم پرداخت نقدی و نسیه معتبر نیست؛ اطلاعات پرداخت را بررسی کنید."
        }
        val lower=cleaned.lowercase(java.util.Locale.ROOT)
        when {
            "duplicate" in lower -> return "این صورتحساب یا شماره آن قبلاً ثبت شده است؛ سوابق ارسال را بررسی کنید."
            "invalid" in lower || "not valid" in lower -> return "یکی از اطلاعات صورتحساب معتبر نیست؛ مشخصات خریدار، کالا و مبالغ را بررسی کنید."
            "unauthorized" in lower || "forbidden" in lower -> return "دسترسی این مؤدی برای این عملیات تأیید نشد؛ اطلاعات اتصال مؤدی را بررسی کنید."
            "timeout" in lower || "timed out" in lower -> return "پاسخ سامانه دیر رسید؛ ابتدا وضعیت همین صورتحساب را استعلام کنید و دوباره ارسال نکنید."
            "دریافت توکن مؤدی" in cleaned -> return "ارتباط امن با سامانه برقرار نشد؛ اطلاعات اتصال مؤدی و اینترنت را بررسی کنید."
            "دریافت کلید سازمان" in cleaned -> return "کلید رمزگذاری سامانه دریافت نشد؛ اتصال اینترنت و دسترسی مؤدی را بررسی کنید."
            "امضا و رمزگذاری صورتحساب" in cleaned -> return "آماده‌سازی امن صورتحساب ناموفق بود؛ کلید خصوصی مؤدی را بررسی کنید."
        }
        if(cleaned.any { it.code in 0x0600..0x06FF }) return cleaned.take(900)
        return "سامانه مؤدیان صورتحساب را نپذیرفت؛ شرح فنی قابل‌فهمی دریافت نشد. اطلاعات خریدار، کالا، مبالغ و تاریخ را بررسی کنید."
    }
    fun describe(e:Throwable,fallback:String)=transport(e)?:fallback
}
internal class SuraServiceException(status:Int,code:String?=null):IllegalStateException(SuraErrors.message(status,code))
