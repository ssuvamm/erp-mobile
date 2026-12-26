package `in`.lumevo.erp

import androidx.compose.ui.draw.scale
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * The Lucide outline set, the same one the ERPNext desk draws. The server names icons in its
 * navigation, so the whole set ships with the app and is looked up by name.
 */
object Icons {
    private lateinit var paths: Lazy<Map<String, String>>
    private val made = HashMap<String, ImageVector>()

    fun load(context: Context) {
        paths = lazy {
            context.assets.open("icons.tsv").bufferedReader().useLines { lines ->
                lines.associate { it.substringBefore('\t') to it.substringAfter('\t') }
            }
        }
    }

    fun preload() { paths.value }
    fun has(name: String) = name in paths.value

    fun get(name: String): ImageVector = made.getOrPut(name) {
        val data = paths.value[name] ?: paths.value.getValue("circle")
        ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).addPath(
            PathParser().parsePathString(data).toNodes(), stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.75f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round
        ).build()
    }
}

/** The desk's module icons are artwork of ERPNext and HRMS. These are the nearest Lucide outlines. */
private val moduleIcons = mapOf(
    "sliders" to "sliders-horizontal", "calculator" to "calculator", "storefront" to "store", "shopping-cart" to "shopping-cart",
    "shelf-rack" to "package", "factory" to "factory", "gantt-chart" to "chart-gantt", "asset-hand" to "hand-coins",
    "quality-seal" to "badge-check", "portal-user" to "circle-user", "briefcase" to "briefcase", "time-clock" to "clock",
    "tree-palm" to "tree-palm", "receipt-card" to "receipt", "wallet" to "wallet", "podium" to "trophy",
    "user-clock" to "user-check", "user-search" to "user-search", "coins-percent" to "percent", "code-app" to "blocks",
    "studio" to "palette", "flow" to "workflow", "users" to "users", "email-envelope" to "mail", "website-browser" to "globe",
    "data-table" to "database", "workflow-builder" to "git-branch", "printing-printer" to "printer",
    "integrations-puzzle" to "puzzle", "integrations-cable" to "cable", "contacts-cards" to "contact",
    "automation-cycle" to "refresh-cw", "geo-globe" to "map-pin", "geo-pin" to "map-pin", "system-monitor" to "monitor",
    "expenses" to "landmark"
)

private val byModule = mapOf(
    "FCRM" to "handshake", "Lead Syncing" to "refresh-cw", "Domain Enrichment" to "sparkles", "Insights" to "chart-pie",
    "Payments" to "credit-card", "Payment Gateways" to "credit-card", "Print Designer" to "printer",
    "VAT India" to "landmark", "Audit Trail" to "history"
)

fun moduleIcon(icon: String, name: String): String {
    byModule[name]?.let { if (icon.isBlank() || icon == "hammer") return it }
    val plain = icon.removeSuffix("-duotone").removeSuffix("-soft")
    return moduleIcons[plain] ?: plain.takeIf { it.isNotBlank() && Icons.has(it) } ?: "layout-grid"
}

private val moduleTones = mapOf(
    "Accounts" to "green", "Selling" to "blue", "Buying" to "orange", "Stock" to "yellow", "Manufacturing" to "purple",
    "Projects" to "indigo", "Assets" to "pink", "Quality" to "teal", "CRM" to "pink", "FCRM" to "pink", "Support" to "blue",
    "Setup" to "gray", "GST India" to "teal", "HR Setup" to "blue", "Shift & Attendance" to "orange", "Leaves" to "green",
    "Expenses" to "purple", "Payroll" to "teal", "Performance" to "yellow", "Recruitment" to "pink"
)
private val spread = listOf("blue", "green", "orange", "purple", "teal", "pink", "yellow")

/** Colours stay with a module everywhere, which makes the grid quick to scan. */
fun moduleTone(name: String) = moduleTones[name] ?: spread[name.sumOf { it.code } % spread.size]

/** Icon of a sidebar entry, or one that says what kind of thing it opens. */
fun entryIcon(icon: String, kind: String): String = icon.takeIf { it.isNotBlank() && Icons.has(it) } ?: when (kind) {
    "Report" -> "chart-column"
    "Dashboard" -> "layout-dashboard"
    "Workspace" -> "house"
    "Web" -> "globe"
    else -> "file-text"
}

private val pointing = setOf("arrow-left", "arrow-right", "arrow-up-right", "chevron-right", "external-link", "log-in", "log-out", "send")

@Composable
fun ErpIcon(name: String, tint: Color = erp.ink, size: Dp = 20.dp, label: String? = null, modifier: Modifier = Modifier) {
    // Icons that point somewhere turn around when the screen reads right to left.
    val turned = name in pointing && LocalLayoutDirection.current == LayoutDirection.Rtl
    Icon(remember(name) { Icons.get(name) }, label, modifier.size(size).then(if (turned) Modifier.scale(-1f, 1f) else Modifier), tint)
}

@Composable
fun IconTile(icon: String, tone: Tone, size: Dp = 40.dp, modifier: Modifier = Modifier) {
    Box(modifier.size(size).clip(RoundedCornerShape(size * 0.3f)).background(tone.bg), Alignment.Center) {
        ErpIcon(icon, tone.fg, size * 0.5f)
    }
}
