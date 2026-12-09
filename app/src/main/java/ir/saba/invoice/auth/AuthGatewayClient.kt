package ir.saba.invoice.auth

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.json.JSONArray
import java.net.HttpURLConnection
import java.net.URL

/**
 * HTTPS-only transport for Saba's central authentication gateway.
 * Never place service-role keys or SMS provider credentials in the APK.
 * The gateway must enforce OTP expiration, throttling and identity uniqueness.
 */
interface OwnerAuthService {
    suspend fun registerWithPassword(input: RegistrationInput): AuthGatewayClient.Session?
    suspend fun loginWithPassword(identifier: String, password: String): AuthGatewayClient.Session
    suspend fun logout(accessToken: String)
    suspend fun readMobile(accessToken: String): String = ""
}

class AuthGatewayClient(
    private val baseUrl: String,
    private val openConnection: (URL) -> HttpURLConnection = { it.openConnection() as HttpURLConnection }
) : OwnerAuthService {
    init {
        require(URL(baseUrl).let { it.protocol == "https" && it.host.isNotBlank() && it.userInfo == null }) { "Authentication requires HTTPS" }
    }

    data class Challenge(val id: String, val maskedMobile: String, val expiresInSeconds: Int)
    data class Session(val accessToken: String, val refreshToken: String) {
        init { require(accessToken.isNotBlank() && refreshToken.isNotBlank()) }
        override fun toString() = "Session([redacted])"
    }

    override suspend fun registerWithPassword(input: RegistrationInput): Session? {
        require(RegistrationValidator.emailPasswordErrors(input).isEmpty())
        val body = JSONObject()
            .put("firstName", input.firstName.trim())
            .put("lastName", input.lastName.trim())
            .put("mobile", RegistrationValidator.normalizeDigits(input.mobile))
            .put("email", input.email.trim())
            .put("password", input.password)
            .put("acceptedTerms", input.acceptedTerms)
            .put("legalVersion", input.legalVersion)
        val result = post("/v1/auth/registration/start", body)
        return when {
            result.has("accessToken") -> session(result)
            result.optString("status") == "email_confirmation_required" -> null
            else -> throw java.io.IOException("Invalid authentication response")
        }
    }

    suspend fun startRegistration(input: RegistrationInput): Challenge {
        require(input.acceptedTerms && input.legalVersion==SuraLegal.VERSION)
        val body = JSONObject()
            .put("firstName", input.firstName)
            .put("lastName", input.lastName)
            .put("nationalId", RegistrationValidator.normalizeDigits(input.nationalId))
            .put("mobile", RegistrationValidator.normalizeDigits(input.mobile))
            .put("email", input.email.trim())
            .put("password", input.password)
            .put("acceptedTerms",input.acceptedTerms)
            .put("legalVersion",input.legalVersion)
        val response = post("/v1/auth/registration/start", body)
        return Challenge(
            response.getString("challengeId"),
            response.getString("maskedMobile"),
            response.optInt("expiresInSeconds", 120)
        )
    }

    suspend fun verifyRegistration(challengeId: String, code: String): Session =
        session(post("/v1/auth/registration/verify", JSONObject()
            .put("challengeId", challengeId)
            .put("code", RegistrationValidator.normalizeDigits(code))))

    override suspend fun loginWithPassword(identifier: String, password: String): Session =
        session(post("/v1/auth/login/password", JSONObject()
            .put("identifier", identifier.trim())
            .put("password", password)))

    suspend fun startSmsLogin(mobile: String): Challenge {
        val response = post("/v1/auth/login/otp/start", JSONObject()
            .put("mobile", RegistrationValidator.normalizeDigits(mobile)))
        return Challenge(response.getString("challengeId"), response.getString("maskedMobile"),
            response.optInt("expiresInSeconds", 120))
    }

    suspend fun verifySmsLogin(challengeId: String, code: String): Session =
        session(post("/v1/auth/login/otp/verify", JSONObject()
            .put("challengeId", challengeId)
            .put("code", RegistrationValidator.normalizeDigits(code))))

    override suspend fun readMobile(accessToken: String): String {
        require(accessToken.isNotBlank())
        return post("/v1/profile/mobile", JSONObject().put("accessToken", accessToken))
            .optString("mobile", "").trim()
    }

    suspend fun updateMobile(accessToken: String, mobile: String): String {
        require(accessToken.isNotBlank())
        val normalized = RegistrationValidator.normalizeDigits(mobile).filter(Char::isDigit)
        require(Regex("09[0-9]{9}").matches(normalized))
        val response = post("/v1/profile/mobile", JSONObject()
            .put("accessToken", accessToken)
            .put("mobile", normalized))
        return response.getString("mobile")
    }

    suspend fun updateOwnerProfile(accessToken: String, fullName: String, mobile: String): String {
        require(accessToken.isNotBlank())
        require(fullName.trim().length in 2..200)
        val normalized = RegistrationValidator.normalizeDigits(mobile).filter(Char::isDigit)
        if (normalized.isNotBlank()) require(Regex("09[0-9]{9}").matches(normalized))
        val body = JSONObject().put("accessToken", accessToken).put("fullName", fullName.trim())
        if (normalized.isNotBlank()) body.put("mobile", normalized)
        return post("/v1/profile/mobile", body).optString("fullName", fullName.trim())
    }

    suspend fun syncTaxpayerProfiles(accessToken: String, profiles: List<TaxpayerDirectoryProfile>) {
        require(accessToken.isNotBlank())
        profiles.chunked(200).forEach { batch ->
            val rows = JSONArray()
            batch.forEach { item ->
                require(item.localTaxpayerId > 0 && item.fullName.isNotBlank())
                rows.put(JSONObject()
                    .put("localTaxpayerId", item.localTaxpayerId)
                    .put("fullName", item.fullName.trim())
                    .put("mobile", RegistrationValidator.normalizeDigits(item.mobile)))
            }
            post("/v1/taxpayer/profiles/sync", JSONObject()
                .put("accessToken", accessToken)
                .put("taxpayers", rows))
        }
    }

    override suspend fun logout(accessToken: String) {
        require(accessToken.isNotBlank())
        post("/v1/auth/logout", JSONObject().put("accessToken", accessToken))
    }

    private fun session(json: JSONObject) = Session(
        json.getString("accessToken"), json.getString("refreshToken"))

    private suspend fun post(path: String, body: JSONObject): JSONObject = withContext(Dispatchers.IO) {
        val connection = openConnection(URL(baseUrl.trimEnd('/') + path))
        try {
            connection.instanceFollowRedirects = false
            connection.useCaches = false
            connection.requestMethod = "POST"
            connection.connectTimeout = 15000
            connection.readTimeout = 15000
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            connection.setRequestProperty("Accept", "application/json")
            connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val status = connection.responseCode
            if (status !in 200..299) {
                throw AuthGatewayException(status, isRegistration = path == "/v1/auth/registration/start", code = ir.saba.invoice.ui.SuraErrors.readCode(connection))
            }
            val text = connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            JSONObject(text)
        } finally {
            connection.disconnect()
        }
    }
}

class AuthGatewayException(val httpStatus: Int, val isRegistration: Boolean = false, val code: String? = null) : Exception(
    when {
        code in setOf("weak_password","email_not_confirmed","user_already_exists","legal_consent_required") -> ir.saba.invoice.ui.SuraErrors.message(httpStatus,code)
        isRegistration && httpStatus == 400 ->
            "سرور ثبت‌نام را نپذیرفت. اگر قبلاً حساب ساخته‌اید، از صفحه ورود استفاده کنید؛ در غیر این صورت ایمیل و شرایط رمز عبور را بررسی کنید. این خطا به‌معنای متفاوت بودن دو رمز نیست."
        isRegistration && httpStatus == 409 ->
            "این ایمیل قبلاً ثبت شده است؛ وارد حساب قبلی شوید. [user_already_exists]"
        isRegistration && httpStatus == 422 ->
            "پذیرش نسخه جاری قوانین و حریم خصوصی الزامی است؛ نسخه برنامه و تیک پذیرش را بررسی کنید."
        httpStatus == 400 -> "اطلاعات واردشده معتبر نیست."
        httpStatus == 401 || httpStatus == 403 ->
            "ایمیل یا رمز عبور صحیح نیست؛ تأیید ایمیل را نیز بررسی کنید."
        httpStatus == 408 || httpStatus == 429 ->
            "درخواست‌های زیادی ارسال شده است؛ کمی بعد تلاش کنید."
        httpStatus == 503 -> "سرویس احراز هویت هنوز آماده نیست."
        else -> "ارتباط با سرویس احراز هویت ناموفق بود."
    }
)

/** Display-only directory fields; never includes tax credentials or national IDs. */
data class TaxpayerDirectoryProfile(val localTaxpayerId: Long, val fullName: String, val mobile: String)
