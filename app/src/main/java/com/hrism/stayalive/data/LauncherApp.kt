package com.hrism.stayalive.data

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.graphics.drawable.toBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.Collator
import java.util.Locale

data class LauncherApp(
    val packageName: String,
    val label: String,
    val uid: Int,
    val icon: ImageBitmap?,
    val launchComponent: String,
)

fun filterLibraryApps(apps: List<LauncherApp>, query: String): List<LauncherApp> {
    val needle = query.trim().lowercase(Locale.ROOT)
    if (needle.isEmpty()) return apps
    return apps.filter { appInfo ->
        appInfo.label.lowercase(Locale.ROOT).contains(needle) ||
            appInfo.packageName.lowercase(Locale.ROOT).contains(needle)
    }
}

object AppRepository {

    suspend fun load(context: Context): List<LauncherApp> = withContext(Dispatchers.IO) {
        val pm = context.packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val infos = pm.queryIntentActivities(intent, 0)
        val ownPackage = context.packageName
        val collator = Collator.getInstance(Locale.getDefault()).apply {
            strength = Collator.PRIMARY
        }

        infos
            .asSequence()
            .filter { it.activityInfo != null && it.activityInfo.packageName != ownPackage }
            .groupBy { it.activityInfo.packageName }
            .values
            .mapNotNull { candidates ->
                val chosen = candidates.firstOrNull { it.activityInfo.enabled } ?: candidates.first()
                val activityInfo = chosen.activityInfo
                val appInfo = activityInfo.applicationInfo ?: return@mapNotNull null
                val label = chosen.loadLabel(pm)?.toString()?.trim().orEmpty()
                    .ifEmpty { activityInfo.packageName }
                LauncherApp(
                    packageName = activityInfo.packageName,
                    label = label,
                    uid = appInfo.uid,
                    icon = runCatching {
                        (chosen.loadIcon(pm) ?: appInfo.loadIcon(pm))
                            .toBitmap(ICON_SIZE, ICON_SIZE, Bitmap.Config.ARGB_8888)
                            .asImageBitmap()
                    }.getOrNull(),
                    launchComponent = ComponentName(activityInfo.packageName, activityInfo.name)
                        .flattenToString(),
                )
            }
            .sortedWith { a, b ->
                val byLabel = collator.compare(a.label, b.label)
                if (byLabel != 0) byLabel else a.packageName.compareTo(b.packageName)
            }
            .toList()
    }

    private const val ICON_SIZE = 128
}
