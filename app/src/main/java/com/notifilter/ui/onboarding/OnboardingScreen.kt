package com.notifilter.ui.onboarding

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.notifilter.data.repo.ProfileApplier
import kotlinx.coroutines.launch
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.notifilter.R
import com.notifilter.ui.common.SystemAccessState
import com.notifilter.ui.common.batteryExemptionIntent
import com.notifilter.ui.common.listenerSettingsIntent
import com.notifilter.ui.common.rememberSystemAccess
import com.notifilter.ui.common.startSafely
import com.notifilter.ui.state.FilterProfile
import com.notifilter.ui.state.UiPrefs
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject

@HiltViewModel
class OnboardingViewModel @Inject constructor(
    private val prefs: UiPrefs,
    private val applier: ProfileApplier,
) : ViewModel() {
    /** Applies the profile's starting modes first, then marks onboarding done (which switches the screen). */
    fun finish(profile: FilterProfile) {
        viewModelScope.launch {
            runCatching { applier.apply(profile) }
            prefs.completeOnboarding(profile)
        }
    }
}

const val ONBOARDING_STEPS = 4

/** Stateful entry: wires system launchers and the ViewModel to the stateless [OnboardingScreen]. */
@Composable
fun OnboardingRoute(onFinished: () -> Unit, viewModel: OnboardingViewModel = hiltViewModel()) {
    val context = LocalContext.current
    val access by rememberSystemAccess()
    val notifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    val contacts = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    OnboardingScreen(
        access = access,
        onOpenListenerSettings = { context.startSafely(listenerSettingsIntent()) },
        onRequestNotifications = {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) notifications.launch(Manifest.permission.POST_NOTIFICATIONS)
        },
        onRequestContacts = { contacts.launch(Manifest.permission.READ_CONTACTS) },
        onRequestBattery = { context.startSafely(batteryExemptionIntent(context)) },
        onFinish = { profile ->
            viewModel.finish(profile)
            onFinished()
        },
    )
}

@Composable
fun OnboardingScreen(
    access: SystemAccessState,
    onOpenListenerSettings: () -> Unit,
    onRequestNotifications: () -> Unit,
    onRequestContacts: () -> Unit,
    onRequestBattery: () -> Unit,
    onFinish: (FilterProfile) -> Unit,
    initialStep: Int = 1,
) {
    var step by rememberSaveable { mutableIntStateOf(initialStep) }
    var profile by rememberSaveable { mutableStateOf(FilterProfile.BALANCED) }
    // Step 2 is a hard gate: without listener access the app cannot do anything.
    val canGoNext = step != 2 || access.listenerAccess

    Scaffold { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(
                stringResource(R.string.onb_step_counter, step, ONBOARDING_STEPS),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Column(
                Modifier.weight(1f).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                when (step) {
                    1 -> StepIntro()
                    2 -> StepListener(access.listenerAccess, onOpenListenerSettings)
                    3 -> StepPermissions(access, onRequestNotifications, onRequestContacts, onRequestBattery)
                    else -> StepProfile(profile) { profile = it }
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (step > 1) {
                    OutlinedButton(onClick = { step -= 1 }, Modifier.weight(1f)) { Text(stringResource(R.string.action_back)) }
                }
                if (step < ONBOARDING_STEPS) {
                    Button(onClick = { step += 1 }, enabled = canGoNext, modifier = Modifier.weight(1f)) {
                        Text(stringResource(R.string.action_next))
                    }
                } else {
                    Button(onClick = { onFinish(profile) }, Modifier.weight(1f)) { Text(stringResource(R.string.action_finish)) }
                }
            }
        }
    }
}

@Composable
private fun StepIntro() {
    Text(stringResource(R.string.onb_1_title), style = MaterialTheme.typography.headlineMedium)
    Text(stringResource(R.string.onb_1_body), style = MaterialTheme.typography.bodyLarge)
}

@Composable
private fun StepListener(granted: Boolean, onOpen: () -> Unit) {
    Text(stringResource(R.string.onb_2_title), style = MaterialTheme.typography.headlineMedium)
    Text(stringResource(R.string.onb_2_body), style = MaterialTheme.typography.bodyLarge)
    OutlinedButton(onClick = onOpen) { Text(stringResource(R.string.onb_2_open)) }
    Text(
        stringResource(if (granted) R.string.onb_2_ok else R.string.onb_2_missing),
        style = MaterialTheme.typography.bodyMedium,
        color = if (granted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
    )
}

@Composable
private fun StepPermissions(
    access: SystemAccessState,
    onNotifications: () -> Unit,
    onContacts: () -> Unit,
    onBattery: () -> Unit,
) {
    Text(stringResource(R.string.onb_3_title), style = MaterialTheme.typography.headlineMedium)
    PermissionRow(R.string.onb_3_notifications, R.string.onb_3_notifications_why, access.postNotifications, onNotifications)
    PermissionRow(R.string.onb_3_contacts, R.string.onb_3_contacts_why, access.contacts, onContacts)
    PermissionRow(R.string.onb_3_battery, R.string.onb_3_battery_why, access.batteryUnrestricted, onBattery)
}

@Composable
private fun PermissionRow(title: Int, why: Int, granted: Boolean, onRequest: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f)) {
            Text(stringResource(title), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(why), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (granted) {
            Text(stringResource(R.string.status_granted), color = MaterialTheme.colorScheme.primary)
        } else {
            OutlinedButton(onClick = onRequest) { Text(stringResource(R.string.onb_3_allow)) }
        }
    }
}

@Composable
private fun StepProfile(selected: FilterProfile, onSelect: (FilterProfile) -> Unit) {
    Text(stringResource(R.string.onb_4_title), style = MaterialTheme.typography.headlineMedium)
    Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterProfile.entries.forEach { profile ->
            val (title, desc) = profileTexts(profile)
            Row(
                Modifier.fillMaxWidth().selectable(selected = profile == selected, role = Role.RadioButton) { onSelect(profile) },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RadioButton(selected = profile == selected, onClick = null)
                Column(Modifier.padding(start = 12.dp)) {
                    Text(stringResource(title), style = MaterialTheme.typography.titleMedium)
                    Text(stringResource(desc), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

private fun profileTexts(profile: FilterProfile): Pair<Int, Int> = when (profile) {
    FilterProfile.MINIMAL_NOISE -> R.string.profile_minimal to R.string.profile_minimal_desc
    FilterProfile.BALANCED -> R.string.profile_balanced to R.string.profile_balanced_desc
    FilterProfile.MESSENGERS_ONLY -> R.string.profile_messengers to R.string.profile_messengers_desc
}
