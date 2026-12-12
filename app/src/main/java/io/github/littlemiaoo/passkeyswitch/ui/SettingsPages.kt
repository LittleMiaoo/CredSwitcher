package io.github.littlemiaoo.passkeyswitch.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.littlemiaoo.passkeyswitch.BuildConfig
import io.github.littlemiaoo.passkeyswitch.R
import io.github.littlemiaoo.passkeyswitch.core.ThemePreference
import io.github.littlemiaoo.passkeyswitch.system.ProjectLinks
import io.github.littlemiaoo.passkeyswitch.system.UpdateResult

@Composable
fun SettingsPage(
    theme: ThemePreference,
    onThemeSelected: (ThemePreference) -> Unit,
    onAbout: () -> Unit,
    onBack: () -> Unit,
) {
    Subpage(stringResource(R.string.settings_title), onBack) {
        SettingsCard {
            PageRow(stringResource(R.string.settings_theme), icon = R.drawable.ic_tune)
            Column(Modifier.selectableGroup().padding(start = 8.dp, end = 8.dp, bottom = 8.dp)) {
                for (option in ThemePreference.entries) {
                    val selected = theme == option
                    val label = when (option) {
                        ThemePreference.SYSTEM -> R.string.theme_system
                        ThemePreference.LIGHT -> R.string.theme_light
                        ThemePreference.DARK -> R.string.theme_dark
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth().selectable(
                            selected = selected,
                            role = Role.RadioButton,
                            onClick = { onThemeSelected(option) },
                        ).padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        RadioButton(selected = selected, onClick = null)
                        Text(stringResource(label), style = MaterialTheme.typography.bodyLarge)
                    }
                }
            }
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
            Modifier.fillMaxWidth().padding(vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            AppIcon(LocalContext.current.packageName, size = 76.dp)
            Text(stringResource(R.string.app_name), style = MaterialTheme.typography.headlineSmall)
            Text(versionLabel(), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        SettingsCard {
            if (ProjectLinks.source.isNotEmpty()) {
                UpdateRow(checking, result, onCheck, onOpenUrl)
                HorizontalDivider()
                PageRow(
                    title = stringResource(R.string.about_source),
                    icon = R.drawable.ic_github,
                    trailingIcon = R.drawable.ic_open_external,
                    modifier = Modifier.clickable(role = Role.Button) { onOpenUrl(ProjectLinks.source) },
                )
                HorizontalDivider()
            }
            val licenseLink = ProjectLinks.license.takeIf(String::isNotEmpty)
            PageRow(
                title = stringResource(R.string.about_license),
                subtitle = stringResource(R.string.license_name),
                icon = R.drawable.ic_fact_check,
                trailingIcon = R.drawable.ic_open_external.takeIf { licenseLink != null },
                modifier = if (licenseLink == null) Modifier else Modifier.clickable(role = Role.Button) {
                    onOpenUrl(licenseLink)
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
    val subtitle = if (checking) stringResource(R.string.update_checking) else when (result) {
        null -> null
        UpdateResult.Current -> stringResource(R.string.update_current)
        is UpdateResult.Available -> stringResource(R.string.update_available, result.tag)
        UpdateResult.Offline -> stringResource(R.string.update_offline)
        UpdateResult.NotFound -> stringResource(R.string.update_not_found)
        UpdateResult.RateLimited -> stringResource(R.string.update_rate_limited)
        is UpdateResult.HttpError -> stringResource(R.string.update_http_error, result.code.toString())
        UpdateResult.InvalidResponse -> stringResource(R.string.update_invalid_response)
        UpdateResult.InvalidVersion -> stringResource(R.string.update_invalid_version)
    }
    PageRow(
        title = stringResource(R.string.action_check_update),
        subtitle = subtitle,
        icon = R.drawable.ic_refresh,
        modifier = Modifier.clickable(enabled = !checking, role = Role.Button, onClick = onCheck),
        checking = checking,
    )
    if (!checking && result != null && result != UpdateResult.Current) {
        val release = result as? UpdateResult.Available
        TextButton(
            modifier = Modifier.padding(start = 12.dp, end = 12.dp, bottom = 8.dp),
            onClick = { onOpenUrl(release?.url ?: ProjectLinks.releases) },
        ) {
            Text(stringResource(if (release == null) R.string.action_open_releases else R.string.action_download))
        }
    }
}

@Composable
private fun PageRow(
    title: String,
    icon: Int,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    trailingIcon: Int? = null,
    checking: Boolean = false,
) {
    Row(
        modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconBlock(icon)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            if (subtitle != null) {
                Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (trailingIcon != null) Icon(painterResource(trailingIcon), contentDescription = null)
        if (checking) CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
    }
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
                title = { Text(title) },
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
            content = content,
        )
    }
}

@Composable
private fun versionLabel(): String {
    val version = BuildConfig.VERSION_NAME + if (BuildConfig.DEBUG) "-debug" else ""
    return stringResource(R.string.about_version, version)
}
