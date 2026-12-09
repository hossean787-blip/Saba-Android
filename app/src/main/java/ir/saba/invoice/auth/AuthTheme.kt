package ir.saba.invoice.auth

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import ir.saba.invoice.R

@Composable
fun AuthTheme(content: @Composable () -> Unit) {
    ir.saba.invoice.ui.SuraTheme(content = content)
}

/**
 * Shared premium authentication shell.
 * Keeps the existing SURA identity and form callbacks intact while giving
 * login, registration and recovery screens one consistent visual language.
 */
@Composable
internal fun AuthLayout(
    title: String,
    subtitle: String,
    content: @Composable ColumnScope.() -> Unit
) {
    val navy = Color(0xFF102C43)
    val navyLight = Color(0xFF174B64)
    val teal = Color(0xFF21A6A0)
    val gold = Color(0xFFD8B56D)
    val ink = Color(0xFF173448)
    val muted = Color(0xFF6D8290)

    Box(
        Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    0f to Color(0xFFF2F7F9),
                    0.48f to Color(0xFFEAF2F5),
                    1f to Color(0xFFF8FAFB)
                )
            )
            .windowInsetsPadding(WindowInsets.safeDrawing)
    ) {
        // Restrained brand accents; the content remains scrollable on compact phones.
        Box(
            Modifier
                .align(Alignment.TopEnd)
                .offset(x = 68.dp, y = (-74).dp)
                .size(210.dp)
                .clip(CircleShape)
                .background(Brush.radialGradient(listOf(Color(0x3321A6A0), Color.Transparent)))
        )
        Box(
            Modifier
                .align(Alignment.BottomStart)
                .offset(x = (-86).dp, y = 76.dp)
                .size(240.dp)
                .clip(CircleShape)
                .background(Brush.radialGradient(listOf(Color(0x22D8B56D), Color.Transparent)))
        )

        Column(
            Modifier
                .fillMaxSize()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 18.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(18.dp)
        ) {
            Column(
                Modifier
                    .widthIn(max = 480.dp)
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(30.dp))
                    .background(Brush.linearGradient(listOf(navy, navyLight, Color(0xFF176B72))))
                    .padding(horizontal = 24.dp, vertical = 22.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = Color.White.copy(alpha = 0.13f),
                        border = androidx.compose.foundation.BorderStroke(1.dp, Color.White.copy(alpha = 0.18f))
                    ) {
                        androidx.compose.foundation.Image(
                            painter = androidx.compose.ui.res.painterResource(R.drawable.sura_brand_icon),
                            contentDescription = "نشان سورا",
                            modifier = Modifier.padding(9.dp).size(58.dp)
                        )
                    }
                    Spacer(Modifier.width(14.dp))
                    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(
                            "SURA",
                            color = Color.White,
                            style = MaterialTheme.typography.headlineMedium,
                            fontWeight = FontWeight.ExtraBold
                        )
                        Text(
                            "مدیریت هوشمند صورتحساب",
                            color = Color.White.copy(alpha = 0.82f),
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(24.dp, 3.dp).clip(CircleShape).background(gold))
                    Spacer(Modifier.width(9.dp))
                    Text(
                        "فضای امن و یکپارچه کسب‌وکار شما",
                        color = Color.White.copy(alpha = 0.9f),
                        style = MaterialTheme.typography.labelLarge
                    )
                }
            }

            Surface(
                modifier = Modifier.widthIn(max = 480.dp).fillMaxWidth(),
                shape = RoundedCornerShape(28.dp),
                color = MaterialTheme.colorScheme.surface,
                shadowElevation = 8.dp,
                tonalElevation = 1.dp,
                border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFFDCE7EB))
            ) {
                Column(
                    Modifier.padding(horizontal = 22.dp, vertical = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(15.dp)
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                        Text(
                            title,
                            color = ink,
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            subtitle,
                            color = muted,
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                    content()
                }
            }

            Row(
                Modifier
                    .widthIn(max = 480.dp)
                    .fillMaxWidth()
                    .padding(top = 1.dp, bottom = 10.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(Modifier.size(5.dp).clip(CircleShape).background(teal))
                Spacer(Modifier.width(8.dp))
                Text(
                    "سورا | صبا گستر اراک",
                    color = Color(0xFF718590),
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Medium
                )
                Spacer(Modifier.width(8.dp))
                Box(Modifier.size(5.dp).clip(CircleShape).background(gold))
            }
        }
    }
}
