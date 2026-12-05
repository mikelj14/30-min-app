package dev.thirtymin.app

import android.app.AppOpsManager
import android.content.Context
import android.content.Intent
import android.os.Process
import android.telecom.TelecomManager
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** An app the user can allow during a block. */
data class AppEntry(val pkg: String, val label: String)

/** Usage access granted: needed to see which app is in front during a pass. */
fun hasUsageAccess(context: Context): Boolean =
    context.getSystemService(AppOpsManager::class.java).unsafeCheckOpNoThrow(
        AppOpsManager.OPSTR_GET_USAGE_STATS,
        Process.myUid(),
        context.packageName
    ) == AppOpsManager.MODE_ALLOWED

/** [pkgs] that can still be launched (uninstalled or disabled ones dropped), A-Z. Slow: IO. */
fun appEntries(context: Context, pkgs: Set<String>): List<AppEntry> {
    val pm = context.packageManager
    return pkgs.mapNotNull { pkg ->
        if (pm.getLaunchIntentForPackage(pkg) == null) return@mapNotNull null
        runCatching {
            AppEntry(pkg, pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString())
        }
            .getOrNull()
    }.sortedBy { it.label.lowercase() }
}

/**
 * Launcher apps that may be allowed, one per package, A-Z. Not 30 Min itself
 * and not the phone apps (the phone button covers calls). Slow: IO.
 */
fun allowableApps(context: Context): List<AppEntry> {
    val pm = context.packageManager
    val telecom = context.getSystemService(TelecomManager::class.java)
    val hidden = setOfNotNull(
        context.packageName,
        telecom.defaultDialerPackage,
        telecom.systemDialerPackage
    )
    return pm.queryIntentActivities(
        Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER),
        0
    ).map { it.activityInfo }
        .filter { it.packageName !in hidden }
        .distinctBy { it.packageName }
        .map { AppEntry(it.packageName, it.applicationInfo.loadLabel(pm).toString()) }
        .sortedBy { it.label.lowercase() }
}

/** App icon, loaded on IO when first shown (no cache: PackageManager keeps its own). */
@Composable
fun AppIcon(pkg: String, size: Dp, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val px = with(LocalDensity.current) { size.roundToPx() }
    val icon by produceState<ImageBitmap?>(null, pkg) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                context.packageManager.getApplicationIcon(pkg).toBitmap(px, px).asImageBitmap()
            }.getOrNull()
        }
    }
    Box(modifier.size(size)) {
        icon?.let { Image(it, contentDescription = null, Modifier.size(size)) }
    }
}

/**
 * Pick allowed apps: search, chosen apps first, then A-Z. Without Usage
 * access an allowed app could not be watched, so the sheet asks for it first.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AllowedAppsSheet(
    chosen: Set<String>,
    usageAccess: Boolean,
    onOpenUsageAccess: () -> Unit,
    onChange: (Set<String>) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val apps by produceState<List<AppEntry>?>(null) {
        value =
            withContext(Dispatchers.IO) {
                runCatching { allowableApps(context) }.getOrDefault(emptyList())
            }
    }
    // Order fixed when the sheet opens, so a ticked row does not jump away under the finger.
    val firstChosen = remember { chosen }
    var query by remember { mutableStateOf("") }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surfaceContainer
    ) {
        Column(
            Modifier.padding(start = 24.dp, end = 24.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Text("Allowed apps", style = MaterialTheme.typography.titleLarge)
            if (!usageAccess) {
                Text(
                    "Allowed apps need Usage access, so the block can come back as soon as " +
                        "you leave them.",
                    style = MaterialTheme.typography.bodyMedium
                )
                Button(onClick = onOpenUsageAccess, Modifier.fillMaxWidth()) {
                    Text("Open Usage access")
                }
                return@Column
            }
            OutlinedTextField(
                query,
                { query = it },
                Modifier.fillMaxWidth(),
                placeholder = { Text("Search apps") },
                singleLine = true
            )
            val shown = apps.orEmpty()
                .filter { query.isBlank() || it.label.contains(query.trim(), ignoreCase = true) }
                .sortedBy { it.pkg !in firstChosen } // stable: A-Z kept inside each group
            if (apps ==
                null
            ) {
                Text("Loading apps…", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            LazyColumn(Modifier.heightIn(max = 480.dp)) {
                items(shown, key = { it.pkg }) { app ->
                    val on = app.pkg in chosen
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .toggleable(on, role = Role.Checkbox) {
                                onChange(if (it) chosen + app.pkg else chosen - app.pkg)
                            }
                            .padding(vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        AppIcon(app.pkg, 40.dp)
                        Text(
                            app.label,
                            Modifier.weight(1f),
                            style = MaterialTheme.typography.bodyLarge
                        )
                        Checkbox(on, onCheckedChange = null)
                    }
                }
            }
        }
    }
}
