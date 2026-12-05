package com.bambusnaptap.ui.i18n

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import com.bambusnaptap.R
import com.bambusnaptap.data.FilamentVariant
import java.util.Locale

/**
 * Reactive, locale-safe text model stored inside ViewModels so live system or per-app
 * language changes immediately re-render every screen with zero stale strings.
 */
sealed interface UiText {
    data class Res(
        @StringRes val resId: Int,
        val args: List<Any> = emptyList(),
    ) : UiText {
        constructor(@StringRes resId: Int, vararg args: Any) : this(resId, args.toList())
    }

    data class Plain(val value: String) : UiText

    data class Bilingual(val zh: String, val en: String) : UiText

    data class Joined(
        val parts: List<UiText>,
        val separator: String = "",
    ) : UiText
}

@Composable
fun currentAppLocale(): Locale {
    val locales = LocalConfiguration.current.locales
    return if (!locales.isEmpty) locales[0] else Locale.getDefault()
}

@Composable
fun isChineseLocale(): Boolean =
    currentAppLocale().language.equals("zh", ignoreCase = true)

@Composable
fun UiText.asString(): String = when (this) {
    is UiText.Plain -> value
    is UiText.Bilingual -> if (isChineseLocale()) zh else en
    is UiText.Joined -> parts.map { it.asString() }.filter { it.isNotEmpty() }.joinToString(separator)
    is UiText.Res -> {
        if (args.isEmpty()) {
            stringResource(resId)
        } else {
            val resolved = Array<Any>(args.size) { idx ->
                val item = args[idx]
                if (item is UiText) item.asString() else item
            }
            stringResource(resId, *resolved)
        }
    }
}

/** Primary swatch display name respecting current locale (`nameZh` in ZH, `nameEn` in EN). */
fun FilamentVariant.primaryDisplayName(isZh: Boolean): String =
    if (isZh) nameZh.ifBlank { nameEn } else nameEn.ifBlank { nameZh }

/** Secondary subtitle shown only in Chinese mode when both ZH and EN names exist. */
fun FilamentVariant.secondaryDisplayName(isZh: Boolean): String? =
    if (isZh && nameZh.isNotBlank() && nameEn.isNotBlank()) nameEn else null

/** Localized material + color title (`name · material` or `material · name`). */
fun FilamentVariant.bilingualTitle(isZh: Boolean, colorFirst: Boolean = false): String {
    val color = primaryDisplayName(isZh)
    return if (colorFirst) "$color · $material" else "$material · $color"
}

/** Reactive bilingual `UiText` for a filament variant inside ViewModel banners/notices. */
fun FilamentVariant.toBilingualUiText(): UiText = UiText.Bilingual(
    zh = "$material · ${nameZh.ifBlank { nameEn }}",
    en = "$material · ${nameEn.ifBlank { nameZh }}",
)

@Composable
fun localizedCategoryName(category: String): String =
    if (category.equals("Support Material", ignoreCase = true)) {
        stringResource(R.string.category_support_material)
    } else {
        category
    }
