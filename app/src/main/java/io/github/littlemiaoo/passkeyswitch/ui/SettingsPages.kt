package io.github.littlemiaoo.passkeyswitch.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.littlemiaoo.passkeyswitch.BuildConfig
import io.github.littlemiaoo.passkeyswitch.R
import io.github.littlemiaoo.passkeyswitch.core.ThemePreference
import io.github.littlemiaoo.passkeyswitch.system.ProjectLinks
import io.github.littlemiaoo.passkeyswitch.system.UpdateResult
import io.github.littlemiaoo.passkeyswitch.ui.theme.LocalAppColors

@Composable
fun SettingsPage(
    theme: ThemePreference,
    onThemeSelected: (ThemePreference) -> Unit,
    onAbout: () -> Unit,
    onBack: () -> Unit,
) {
    Subpage(stringResource(R.string.settings_title), onBack) {
        SettingsCard {
            Text(
                text = stringResource(R.string.settings_theme),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier
                    .padding(start = 18.dp, end = 18.dp, top = 14.dp, bottom = 10.dp)
                    .semantics { heading() },
            )
            ThemeSelector(
                theme = theme,
                onThemeSelected = onThemeSelected,
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
            )
        }
        SettingsCard {
            PageRow(
                title = stringResource(R.string.about_title),
                subtitle = versionLabel(),
                icon = R.drawable.ic_info,
                trailingIcon = R.drawable.ic_chevron_right,
                modifier = Modifier.clickable(role = Role.Button, onClick = onAbout),
            )
        }
    }
}

// 窄屏或大字号下横排放不下时改为竖排，避免文字被截断
@Composable
private fun ThemeSelector(
    theme: ThemePreference,
    onThemeSelected: (ThemePreference) -> Unit,
    modifier: Modifier = Modifier,
) {
    val labels = ThemePreference.entries.map { option ->
        option to stringResource(themeLabel(option))
    }
    val pillTextStyle = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold)
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val widestPx = labels.maxOf { (_, label) ->
            measurer.measure(label, style = pillTextStyle).size.width
        }
        val horizontalSlots = labels.size
        val perSlotAvailablePx = with(density) {
            // 外层内边距 4.dp × 2，每段文字左右留白 10.dp × 2
            ((maxWidth - 8.dp) / horizontalSlots - 20.dp).toPx()
        }
        val useSingleRow = maxWidth >= 240.dp && widestPx <= perSlotAvailablePx
        if (useSingleRow) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .selectableGroup()
                        .padding(4.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    labels.forEach { (option, label) ->
                        val selected = theme == option
                        Surface(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(12.dp))
                                .selectable(
                                    selected = selected,
                                    role = Role.RadioButton,
                                    onClick = { onThemeSelected(option) },
                                ),
                            shape = RoundedCornerShape(12.dp),
                            color = if (selected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent,
                        ) {
                            Box(
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 10.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = label,
                                    style = pillTextStyle,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                    color = if (selected) {
                                        MaterialTheme.colorScheme.onPrimaryContainer
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                    maxLines = 1,
                                    softWrap = false,
                                    textAlign = TextAlign.Center,
                                )
                            }
                        }
                    }
                }
            }
        } else {
            Column(
                modifier = Modifier.fillMaxWidth().selectableGroup(),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                labels.forEach { (option, label) ->
                    val selected = theme == option
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .selectable(
                                selected = selected,
                                role = Role.RadioButton,
                                onClick = { onThemeSelected(option) },
                            ),
                        shape = RoundedCornerShape(14.dp),
                        color = if (selected) {
                            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
                        } else {
                            Color.Transparent
                        },
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            RadioButton(selected = selected, onClick = null)
                            Text(
                                text = label,
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun themeLabel(option: ThemePreference): Int = when (option) {
    ThemePreference.SYSTEM -> R.string.theme_system
    ThemePreference.LIGHT -> R.string.theme_light
    ThemePreference.DARK -> R.string.theme_dark
}

@Composable
fun AboutPage(
    checking: Boolean,
    result: UpdateResult?,
    onCheck: () -> Unit,
    onOpenUrl: (String) -> Unit,
    onBack: () -> Unit,
) {
    Subpage(stringResource(R.string.about_title), onBack) {
        Column(
            Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            AppIcon(LocalContext.current.packageName, size = 76.dp)
            Text(
                text = stringResource(R.string.app_name),
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
            )
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
            ) {
                Text(
                    text = versionLabel(),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                )
            }
        }
        SettingsCard {
            if (ProjectLinks.source.isNotEmpty()) {
                UpdateRow(checking, result, onCheck, onOpenUrl)
                SoftDivider()
                PageRow(
                    title = stringResource(R.string.about_source),
                    subtitle = ProjectLinks.source.removePrefix("https://"),
                    icon = R.drawable.ic_github,
                    trailingIcon = R.drawable.ic_open_external,
                    trailingIconSize = 20.dp,
                    modifier = Modifier.clickable(role = Role.Button) { onOpenUrl(ProjectLinks.source) },
                )
                SoftDivider()
            }
            val licenseLink = ProjectLinks.license.takeIf(String::isNotEmpty)
            PageRow(
                title = stringResource(R.string.about_license),
                subtitle = stringResource(R.string.license_name),
                icon = R.drawable.ic_fact_check,
                trailingIcon = R.drawable.ic_open_external.takeIf { licenseLink != null },
                trailingIconSize = 20.dp,
                modifier = if (licenseLink == null) {
                    Modifier
                } else {
                    Modifier.clickable(role = Role.Button) { onOpenUrl(licenseLink) }
                },
            )
        }
    }
}

@Composable
private fun UpdateRow(
    checking: Boolean,
    result: UpdateResult?,
    onCheck: () -> Unit,
    onOpenUrl: (String) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val appColors = LocalAppColors.current
    val subtitle = if (checking) {
        stringResource(R.string.update_checking)
    } else {
        when (result) {
            null -> stringResource(R.string.update_idle_hint)
            UpdateResult.Current -> stringResource(R.string.update_current)
            is UpdateResult.Available -> stringResource(R.string.update_available, result.tag)
            UpdateResult.Offline -> stringResource(R.string.update_offline)
            UpdateResult.NotFound -> stringResource(R.string.update_not_found)
            UpdateResult.RateLimited -> stringResource(R.string.update_rate_limited)
            is UpdateResult.HttpError -> stringResource(R.string.update_http_error, result.code.toString())
            UpdateResult.InvalidResponse -> stringResource(R.string.update_invalid_response)
            UpdateResult.InvalidVersion -> stringResource(R.string.update_invalid_version)
        }
    }
    val subtitleColor = if (checking) {
        colors.onSurfaceVariant
    } else {
        when (result) {
            null -> colors.onSurfaceVariant
            UpdateResult.Current -> appColors.successIndicator
            is UpdateResult.Available -> colors.primary
            else -> colors.error
        }
    }
    Column {
        PageRow(
            title = stringResource(R.string.action_check_update),
            subtitle = subtitle,
            subtitleColor = subtitleColor,
            subtitleBold = !checking && result is UpdateResult.Available,
            icon = R.drawable.ic_refresh,
            modifier = Modifier.clickable(enabled = !checking, role = Role.Button, onClick = onCheck),
            checking = checking,
        )
        if (!checking && result != null && result != UpdateResult.Current) {
            val release = result as? UpdateResult.Available
            val actionModifier = Modifier.padding(start = 72.dp, end = 16.dp, bottom = 14.dp)
            val buttonPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp)
            if (release != null) {
                FilledTonalButton(
                    modifier = actionModifier,
                    contentPadding = buttonPadding,
                    onClick = { onOpenUrl(release.url) },
                ) {
                    Text(stringResource(R.string.action_download))
                }
            } else {
                OutlinedButton(
                    modifier = actionModifier,
                    contentPadding = buttonPadding,
                    onClick = { onOpenUrl(ProjectLinks.releases) },
                ) {
                    Text(stringResource(R.string.action_open_releases))
                }
            }
        }
    }
}

@Composable
private fun PageRow(
    title: String,
    icon: Int,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    subtitleColor: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    subtitleBold: Boolean = false,
    trailingIcon: Int? = null,
    trailingIconSize: Dp = 24.dp,
    checking: Boolean = false,
) {
    Row(
        modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconBlock(icon)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            if (subtitle != null) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = subtitleColor,
                    fontWeight = if (subtitleBold) FontWeight.SemiBold else FontWeight.Normal,
                )
            }
        }
        if (trailingIcon != null) {
            Icon(
                painter = painterResource(trailingIcon),
                contentDescription = null,
                modifier = Modifier.size(trailingIconSize),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (checking) CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
    }
}

@Composable
private fun SoftDivider() {
    HorizontalDivider(
        modifier = Modifier.padding(start = 72.dp, end = 16.dp),
        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
    )
}

@Composable
private fun SettingsCard(content: @Composable ColumnScope.() -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surfaceContainer,
        shape = RoundedCornerShape(22.dp),
    ) {
        Column(content = content)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Subpage(title: String, onBack: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text(title, fontWeight = FontWeight.SemiBold) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(painterResource(R.drawable.ic_arrow_back), stringResource(R.string.action_back))
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
            )
        },
    ) { insets ->
        Column(
            Modifier.padding(insets).fillMaxSize().verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            content()
            Spacer(Modifier.height(12.dp))
        }
    }
}

@Composable
private fun versionLabel(): String {
    val version = BuildConfig.VERSION_NAME + if (BuildConfig.DEBUG) "-debug" else ""
    return stringResource(R.string.about_version, version)
}
