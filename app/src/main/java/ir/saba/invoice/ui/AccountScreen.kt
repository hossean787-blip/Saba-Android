package ir.saba.invoice.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import kotlinx.coroutines.launch
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.text.NumberFormat
import java.util.Locale

private val accountNavy = SuraPalette.Midnight
private val accountTeal = SuraPalette.Teal
private val accountGold = SuraPalette.Gold
private val accountText = SuraPalette.Navy
private val accountNumber = NumberFormat.getIntegerInstance(Locale.forLanguageTag("fa-IR"))

/**
 * Owner-only account hub. Personal information is shown only after server login.
 * Password/mobile edits and charge purchase are NOT claimed as complete when
 * the backend does not expose authenticated endpoints for these actions.
 */
@Composable
fun AccountScreen(
    ownerId: String,
    taxpayerCharge: Long?,
    ownerCharge: Long?,
    busy: Boolean,
    ownerName: String?,
    ownerEmail: String?,
    onTransferCharge: () -> Unit,
    onLogout: () -> Unit,
    onExcelAction: (String, String) -> Unit = { _, _ -> },
    onSaveProfile: suspend (String, String) -> Unit = { _, _ -> }
) {
    key(ownerId) { AccountContent(ownerId,taxpayerCharge,ownerCharge,busy,ownerName,ownerEmail,onTransferCharge,onLogout,onExcelAction,onSaveProfile) }
}

@Composable
private fun AccountContent(
    ownerId: String, taxpayerCharge: Long?, ownerCharge: Long?, busy: Boolean,
    ownerName: String?, ownerEmail: String?, onTransferCharge: () -> Unit, onLogout: () -> Unit,
    onExcelAction: (String, String) -> Unit,
    onSaveProfile: suspend (String, String) -> Unit
) {
    val scope = rememberCoroutineScope()
    var savingMobile by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf<AccountAction?>(null) }
    var excelAction by remember { mutableStateOf<String?>(null) }
    val context = LocalContext.current
    // Account-scoped, device-local profile. Never misrepresent this as a server update.
    val profileKey: String? = remember(ownerId) { runCatching { ir.saba.invoice.security.AccountScope.of(ownerId).storageKey }.getOrNull() }
    // Do not assign old email-scoped contact details to a different UUID after email reassignment.
    val profilePrefs = remember { context.getSharedPreferences("sura_owner_profile_local_v2", android.content.Context.MODE_PRIVATE) }
    var localName by remember(profileKey) { mutableStateOf(profileKey?.let { profilePrefs.getString("name_$it", "") }.orEmpty()) }
    var localMobile by remember(profileKey) { mutableStateOf(profileKey?.let { profilePrefs.getString("mobile_$it", "") }.orEmpty()) }
    var editingProfile by remember { mutableStateOf(false) }
    var editName by remember { mutableStateOf("") }
    var editMobile by remember { mutableStateOf("") }
    var profileError by remember { mutableStateOf("") }
    val displayName = localName.ifBlank { ownerName?.takeIf(String::isNotBlank) ?: "مالک حساب سورا" }
    fun openProfile() {
        editName = localName.ifBlank { ownerName.orEmpty() }
        editMobile = localMobile
        profileError = ""
        editingProfile = true
    }
    Column(
        Modifier.fillMaxSize().background(SuraPalette.Canvas)
            .verticalScroll(rememberScrollState()).padding(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Card(
            shape = RoundedCornerShape(22.dp),
            colors = CardDefaults.cardColors(containerColor = Color.White),
            elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
        ) {
            Row(Modifier.fillMaxWidth().padding(15.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(Modifier.size(60.dp).clip(CircleShape)
                    .background(SuraPalette.Soft), contentAlignment = Alignment.Center) {
                    Icon(Icons.Default.AccountCircle, contentDescription = null,
                        tint = Color(0xFF39739A), modifier = Modifier.size(42.dp))
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(displayName, color = accountText, fontWeight = FontWeight.Bold,
                        style = MaterialTheme.typography.titleMedium)
                    Text(ownerEmail ?: "ایمیل ثبت نشده", color = SuraPalette.Muted,
                        style = MaterialTheme.typography.bodySmall, maxLines = 1,
                        overflow = TextOverflow.Ellipsis)
                    Text(localMobile.ifBlank { "موبایل ثبت نشده" }, color = SuraPalette.Muted,
                        style = MaterialTheme.typography.bodySmall)
                }
                TextButton(onClick = ::openProfile, enabled = !busy && profileKey != null,
                    modifier = Modifier.testTag("personalInfo")) {
                    Icon(Icons.Default.Person, contentDescription = null, tint = SuraPalette.Teal)
                    Spacer(Modifier.width(4.dp))
                    Text("اطلاعات شخصی", style = MaterialTheme.typography.labelSmall,
                        color = SuraPalette.Teal)
                }
            }
        }
        Card(Modifier.fillMaxWidth(),shape=RoundedCornerShape(20.dp),
            colors=CardDefaults.cardColors(containerColor=SuraPalette.Ocean)) {
            Row(Modifier.fillMaxWidth().padding(16.dp),horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                AccountBalance("اعتبار کیف پول مالک",ownerCharge,Modifier.weight(1f))
                AccountBalance("اعتبار مؤدی انتخاب‌شده",taxpayerCharge,Modifier.weight(1f))
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            AccountActionTile("تغییر رمز عبور", "",
                Icons.Default.Edit, Color(0xFFE8EDFB), Color(0xFF515FAD),
                Modifier.weight(1f), !busy, "changePassword") { selected = AccountAction.PASSWORD }
            AccountActionTile("تغییر شماره موبایل", "",
                Icons.Default.AccountCircle, SuraPalette.Soft, SuraPalette.Teal,
                Modifier.weight(1f), !busy, "changeMobile") { openProfile() }
        }
        Row(Modifier.fillMaxWidth()) {
            AccountActionTile("انتقال شارژ به مودیان", "",
                Icons.AutoMirrored.Filled.List, Color(0xFFE3F5F0), Color(0xFF14866D),
                Modifier.fillMaxWidth(), !busy, "transferCharge", onTransferCharge)
        }
        Card(shape = RoundedCornerShape(22.dp), modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = Color.White),
            elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.AutoMirrored.Filled.List, null, tint = Color(0xFF11846E))
                    Text("مدیریت اطلاعات اکسل", style = MaterialTheme.typography.titleMedium,
                        color = accountText, fontWeight = FontWeight.Bold)
                }
                ExcelActionRow("ورود اطلاعات", Icons.Default.Add,
                    SuraPalette.Soft, SuraPalette.Teal,
                    !busy, "excelImport", onTaxpayers = { onExcelAction("import", "taxpayers") },
                    onCustomers = { onExcelAction("import", "customers") })
                ExcelActionRow("خروجی اطلاعات", Icons.AutoMirrored.Filled.List,
                    Color(0xFFFFEBF0), Color(0xFFAC4767),
                    !busy, "excelExport", onTaxpayers = { onExcelAction("export", "taxpayers") },
                    onCustomers = { onExcelAction("export", "customers") })
                ExcelActionRow("دریافت فایل الگو", Icons.Default.Edit,
                    Color(0xFFFFF4E1), Color(0xFFAA7827),
                    !busy, "excelTemplate", onTaxpayers = { onExcelAction("template", "taxpayers") },
                    onCustomers = { onExcelAction("template", "customers") })
                OutlinedButton(
                    onClick = { onExcelAction("template", "identifiers") },
                    enabled = !busy,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth().testTag("identifierExcelTemplate"),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = accountTeal)
                ) {
                    Icon(Icons.AutoMirrored.Filled.List, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text("دریافت الگوی اکسل شناسه کالا و خدمات (۱۰ ردیف)",
                        style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                }
            }
        }
        OutlinedButton(onClick = onLogout, enabled = !busy,
            modifier = Modifier.fillMaxWidth().testTag("accountLogout")) {
            Text("خروج از حساب")
        }
    }

    excelAction?.let { action ->
        AlertDialog(
            onDismissRequest = { excelAction = null },
            title = { Text(when (action) {
                "import" -> "ورود از اکسل"
                "export" -> "خروجی اکسل"
                else -> "دریافت فایل الگو"
            }) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("نوع اطلاعات را انتخاب کنید:")
                    TextButton(onClick = { excelAction = null; onExcelAction(action, "taxpayers") }) {
                        Text("مودیان")
                    }
                    TextButton(onClick = { excelAction = null; onExcelAction(action, "customers") }) {
                        Text("مشتریان")
                    }
                }
            },
            confirmButton = { TextButton(onClick = { excelAction = null }) { Text("بستن") } }
        )
    }
    if (editingProfile) AlertDialog(
        onDismissRequest = { editingProfile = false },
        title = { Text("ویرایش مشخصات مالک") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(editName, { editName = it.take(100) },
                    label = { Text("نام و نام خانوادگی") }, singleLine = true)
                OutlinedTextField(editMobile, {
                    editMobile = it.map { ch -> when (ch) {
                        in '۰'..'۹' -> ('0'.code + ch.code - '۰'.code).toChar()
                        in '٠'..'٩' -> ('0'.code + ch.code - '٠'.code).toChar()
                        else -> ch
                    } }.filter(Char::isDigit).take(11).joinToString("")
                }, label = { Text("شماره موبایل") }, singleLine = true, modifier = Modifier.testTag("profileMobileInput"))
                Text("ایمیل ورود: " + ownerEmail.orEmpty(), style = MaterialTheme.typography.bodySmall)
                Text("شماره موبایل بدون کد تأیید در حساب شما ثبت می‌شود و در بانک اطلاعات سورا مدیر نمایش داده خواهد شد.",
                    style = MaterialTheme.typography.bodySmall)
                if (profileError.isNotBlank()) Text(profileError, color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = { TextButton(enabled = !savingMobile, onClick = {
            val key = profileKey
            if (key == null) profileError = "ابتدا وارد حساب شوید."
            else if (editName.isBlank()) profileError = "نام را وارد کنید."
            else if (editMobile.isNotBlank() && !Regex("09[0-9]{9}").matches(editMobile))
                profileError = "شماره موبایل باید ۱۱ رقم و با ۰۹ آغاز شود."
            else {
                savingMobile = true
                scope.launch {
                    try {
                        onSaveProfile(editName.trim(), editMobile)
                        if (!profilePrefs.edit().putString("name_$key", editName.trim()).commit())
                            error("ذخیره نام انجام نشد.")
                        localName = editName.trim()
                        localMobile = editMobile
                        editingProfile = false
                    } catch (e: Exception) {
                        profileError = e.message ?: "ثبت شماره در حساب انجام نشد؛ دوباره تلاش کنید."
                    } finally { savingMobile = false }
                }
            }
        }, modifier = Modifier.testTag("profileSaveMobile")) { Text(if (savingMobile) "در حال ثبت…" else "ذخیره اطلاعات") } },
        dismissButton = { TextButton(enabled = !savingMobile, onClick = { editingProfile = false }) { Text("انصراف") } }
    )

    selected?.let { action ->
        val title = when (action) {
            AccountAction.PROFILE -> "اطلاعات شخصی مالک"
            AccountAction.PASSWORD -> "تغییر رمز عبور"
            AccountAction.MOBILE -> "تغییر شماره موبایل"
            AccountAction.PURCHASE -> "خرید شارژ"
        }
        AlertDialog(
            onDismissRequest = { selected = null },
            shape = RoundedCornerShape(26.dp),
            containerColor = SuraPalette.Canvas,
            title = { Text(title, color = accountText, fontWeight = FontWeight.Bold) },
            text = {
                when (action) {
                    AccountAction.PROFILE -> Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("نام: " + (ownerName?.takeIf(String::isNotBlank) ?: "از سرور دریافت نشده"))
                        Text("ایمیل حساب: " + (ownerEmail ?: "از سرور دریافت نشده"))
                        Text("شماره موبایل: از سرور دریافت نشده")
                        Text("اطلاعات این بخش صرفاً از ورود تأییدشده همین نشست نمایش داده می‌شود.",
                            color = SuraPalette.Muted, style = MaterialTheme.typography.bodySmall)
                    }
                    AccountAction.PASSWORD ->
                        Text("برای تغییر ایمن رمز، سرویس احراز هویت باید رمز فعلی را بررسی و تغییر رمز جدید را در سرور ثبت کند. این خدمت هنوز در سرور متصل نشده است؛ رمز فعلی شما تغییر نکرده است.")
                    AccountAction.MOBILE ->
                        Text("شماره موبایل را از بخش اطلاعات شخصی وارد و ذخیره کنید؛ کد تأیید پیامکی نیاز نیست.")
                    AccountAction.PURCHASE ->
                        Text("خرید شارژ آنلاین نیازمند درگاه پرداخت، ثبت تراکنش و تأیید سهمیه از سرور است. فعلاً خرید واقعی فعال نیست و هیچ وجهی دریافت نمی‌شود.")
                }
            },
            confirmButton = {
                TextButton(onClick = { selected = null }) { Text("متوجه شدم") }
            }
        )
    }
}

private enum class AccountAction { PROFILE, PASSWORD, MOBILE, PURCHASE }

@Composable
private fun ExcelActionRow(
    title: String, icon: ImageVector, background: Color, accent: Color,
    enabled: Boolean, tag: String, onTaxpayers: () -> Unit, onCustomers: () -> Unit
) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
            .background(background).testTag(tag)
            .padding(horizontal = 9.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(21.dp))
        Text(title, color = accountText, fontWeight = FontWeight.Bold,
            style = MaterialTheme.typography.labelMedium, modifier = Modifier.weight(1.2f),
            maxLines = 2)
        OutlinedButton(onClick = onTaxpayers, enabled = enabled,
            contentPadding = PaddingValues(horizontal = 7.dp, vertical = 1.dp),
            modifier = Modifier.weight(1f).heightIn(min = 39.dp)) {
            Text("مودیان", maxLines = 1, style = MaterialTheme.typography.labelSmall)
        }
        OutlinedButton(onClick = onCustomers, enabled = enabled,
            contentPadding = PaddingValues(horizontal = 7.dp, vertical = 1.dp),
            modifier = Modifier.weight(1f).heightIn(min = 39.dp)) {
            Text("مشتریان", maxLines = 1, style = MaterialTheme.typography.labelSmall)
        }
    }
}

@Composable
private fun AccountBalance(label: String, value: Long?, modifier: Modifier = Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label, color = SuraPalette.OnDark, style = MaterialTheme.typography.labelSmall)
        Text(value?.let { accountNumber.format(it) } ?: "—", color = accountGold,
            fontWeight = FontWeight.ExtraBold, style = MaterialTheme.typography.titleLarge)
    }
}

@Composable
private fun AccountActionTile(
    title: String, subtitle: String, icon: ImageVector,
    surface: Color, accent: Color, modifier: Modifier,
    enabled: Boolean, tag: String, onClick: () -> Unit
) {
    Card(
        modifier = modifier.height(80.dp).testTag(tag)
            .clickable(enabled = enabled, onClick = onClick),
        shape = RoundedCornerShape(23.dp),
        colors = CardDefaults.cardColors(containerColor = surface)
    ) {
        Row(
            Modifier.fillMaxSize().padding(horizontal = 10.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Box(Modifier.size(36.dp).clip(RoundedCornerShape(12.dp))
                .background(Color.White.copy(alpha = 0.74f)), contentAlignment = Alignment.Center) {
                Icon(icon, contentDescription = null, modifier = Modifier.size(21.dp), tint = accent)
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(title, color = accountText, fontWeight = FontWeight.Bold,
                    style = MaterialTheme.typography.bodyMedium, maxLines = 2,
                    overflow = TextOverflow.Ellipsis)
                if (subtitle.isNotBlank()) Text(subtitle, color = accent, style = MaterialTheme.typography.labelSmall,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}
