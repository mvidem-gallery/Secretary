package com.notifilter.di

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.preferencesDataStoreFile
import androidx.room.Room
import com.notifilter.R
import com.notifilter.anonymize.Anonymizer
import com.notifilter.anonymize.AndroidContactNameSource
import com.notifilter.anonymize.ContactNameSource
import com.notifilter.anonymize.LayeredAnonymizer
import com.notifilter.anonymize.SensitiveApps
import com.notifilter.classify.Classifier
import com.notifilter.classify.CompositeClassifier
import com.notifilter.classify.OnDeviceClassifier
import com.notifilter.classify.OrtTextEncoderFactory
import com.notifilter.data.model.InstalledModelSource
import com.notifilter.data.model.LocalModelRepository
import com.notifilter.data.model.ModelRepository
import com.notifilter.data.model.TextEncoderFactory
import com.notifilter.data.remote.SecretCipher
import com.notifilter.data.remote.KeystoreSecretCipher
import com.notifilter.data.remote.ServerApiSource
import com.notifilter.data.remote.ServerClientFactory
import com.notifilter.data.remote.ServerSettingsRepository
import com.notifilter.data.remote.ServerSettingsSource
import com.notifilter.dataset.DatasetAdmin
import com.notifilter.dataset.DatasetAdminRepository
import com.notifilter.classify.KeywordLists
import com.notifilter.classify.KeywordsProvider
import com.notifilter.classify.RuleClassifier
import com.notifilter.classify.RuleSettingsSource
import com.notifilter.data.AppRuleDao
import com.notifilter.data.AppStatsDao
import com.notifilter.data.DatasetDao
import com.notifilter.data.JournalDao
import com.notifilter.data.MIGRATION_1_2
import com.notifilter.data.NotiFilterDatabase
import com.notifilter.data.repo.JournalRepository
import com.notifilter.data.repo.JournalSource
import com.notifilter.data.repo.ProfileApplier
import com.notifilter.data.repo.ProfileApps
import com.notifilter.data.repo.ProfileAppsProvider
import com.notifilter.data.repo.RulesProfileApplier
import com.notifilter.data.repo.RulesRepository
import com.notifilter.data.repo.RulesSource
import com.notifilter.data.repo.AppSettingsRepository
import com.notifilter.data.repo.SettingsSource
import com.notifilter.dataset.LabelingRepository
import com.notifilter.dataset.LabelingSource
import com.notifilter.notify.AndroidDatasetNotifier
import com.notifilter.notify.AndroidRestoredNotifier
import com.notifilter.notify.AndroidSummaryNotifier
import com.notifilter.notify.DatasetNotifier
import com.notifilter.notify.SummaryNotifier
import com.notifilter.work.AndroidWorkManagerHolder
import com.notifilter.work.WorkManagerHolder
import com.notifilter.notify.RestoredNotifier
import com.notifilter.pipeline.OwnPackage
import com.notifilter.BuildConfig
import com.notifilter.dataset.debug.DebugBuild
import com.notifilter.dataset.debug.DebugNotificationPoster
import com.notifilter.dataset.debug.DebugTools
import com.notifilter.dataset.debug.DebugToolsRepository
import com.notifilter.notify.AndroidDebugNotificationPoster
import com.notifilter.service.reliability.AndroidEnabledListenerPackages
import com.notifilter.service.reliability.BuildDeviceHintSource
import com.notifilter.service.reliability.DeviceHintSource
import com.notifilter.service.reliability.EnabledListenerPackages
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.time.Clock
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object DataModule {
    @Provides @Singleton
    fun database(@ApplicationContext context: Context): NotiFilterDatabase =
        Room.databaseBuilder(context, NotiFilterDatabase::class.java, NotiFilterDatabase.NAME)
            .addMigrations(MIGRATION_1_2)
            .build()

    @Provides @Singleton
    fun settingsStore(@ApplicationContext context: Context): DataStore<Preferences> =
        PreferenceDataStoreFactory.create { context.preferencesDataStoreFile("settings") }

    @Provides fun datasetDao(db: NotiFilterDatabase): DatasetDao = db.datasetDao()
    @Provides fun journalDao(db: NotiFilterDatabase): JournalDao = db.journalDao()
    @Provides fun appRuleDao(db: NotiFilterDatabase): AppRuleDao = db.appRuleDao()
    @Provides fun appStatsDao(db: NotiFilterDatabase): AppStatsDao = db.appStatsDao()
}

@Module
@InstallIn(SingletonComponent::class)
object PipelineModule {
    @Provides @Singleton
    fun clock(): Clock = Clock.systemDefaultZone()

    @Provides @OwnPackage
    fun ownPackage(@ApplicationContext context: Context): String = context.packageName

    @Provides @DebugBuild
    fun debugBuild(): Boolean = BuildConfig.DEBUG

    @Provides @Singleton
    fun keywords(@ApplicationContext context: Context): KeywordsProvider {
        val parsed by lazy {
            KeywordLists.parse(
                context.resources.openRawResource(R.raw.default_keywords).bufferedReader().use { it.readText() },
            )
        }
        return KeywordsProvider { parsed }
    }

    @Provides @Singleton
    fun sensitiveApps(@ApplicationContext context: Context): SensitiveApps = SensitiveApps.parse(
        context.resources.openRawResource(R.raw.sensitive_apps).bufferedReader().use { it.readText() },
    )

    @Provides @Singleton
    fun profileApps(@ApplicationContext context: Context): ProfileAppsProvider {
        val parsed by lazy {
            ProfileApps.parse(context.resources.openRawResource(R.raw.profile_apps).bufferedReader().use { it.readText() })
        }
        return ProfileAppsProvider { parsed }
    }

    /**
     * Rules always; the imported model only when the rules were not confident and there is a model that is switched
     * on. The server classifiers (`classify/RemoteClassifier.kt`) stay in the code but are not wired.
     */
    @Provides @Singleton
    fun classifier(rules: RuleClassifier, model: OnDeviceClassifier): Classifier = CompositeClassifier(
        rules = rules,
        remote = model,
        remoteEnabled = model::isEnabled,
    )
}

@Module
@InstallIn(SingletonComponent::class)
abstract class BindingsModule {
    @Binds abstract fun modelRepository(impl: LocalModelRepository): ModelRepository
    @Binds abstract fun installedModel(impl: LocalModelRepository): InstalledModelSource
    @Binds abstract fun textEncoders(impl: OrtTextEncoderFactory): TextEncoderFactory
    @Binds abstract fun anonymizer(impl: LayeredAnonymizer): Anonymizer
    @Binds abstract fun contactNames(impl: AndroidContactNameSource): ContactNameSource
    @Binds abstract fun ruleSettings(impl: RulesRepository): RuleSettingsSource
    @Binds abstract fun rulesSource(impl: RulesRepository): RulesSource
    @Binds abstract fun journalSource(impl: JournalRepository): JournalSource
    @Binds abstract fun profileApplier(impl: RulesProfileApplier): ProfileApplier
    @Binds abstract fun restoredNotifier(impl: AndroidRestoredNotifier): RestoredNotifier
    @Binds abstract fun dailyCounters(impl: com.notifilter.data.repo.DataStoreDailyCounters): com.notifilter.data.repo.DailyCounters
    @Binds abstract fun settingsSource(impl: AppSettingsRepository): SettingsSource
    @Binds abstract fun labelingSource(impl: LabelingRepository): LabelingSource
    @Binds abstract fun datasetNotifier(impl: AndroidDatasetNotifier): DatasetNotifier
    @Binds abstract fun summaryNotifier(impl: AndroidSummaryNotifier): SummaryNotifier
    @Binds abstract fun workManagerHolder(impl: AndroidWorkManagerHolder): WorkManagerHolder
    @Binds abstract fun serverSettings(impl: ServerSettingsRepository): ServerSettingsSource
    @Binds abstract fun secretCipher(impl: KeystoreSecretCipher): SecretCipher
    @Binds abstract fun serverApiSource(impl: ServerClientFactory): ServerApiSource
    @Binds abstract fun datasetAdmin(impl: DatasetAdminRepository): DatasetAdmin
    @Binds abstract fun debugTools(impl: DebugToolsRepository): DebugTools
    @Binds abstract fun debugPoster(impl: AndroidDebugNotificationPoster): DebugNotificationPoster
    @Binds abstract fun enabledListeners(impl: AndroidEnabledListenerPackages): EnabledListenerPackages
    @Binds abstract fun deviceHints(impl: BuildDeviceHintSource): DeviceHintSource
}
