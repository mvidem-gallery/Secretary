package com.notifilter.di

import android.content.Context
import androidx.room.Room
import com.notifilter.R
import com.notifilter.anonymize.Anonymizer
import com.notifilter.anonymize.AndroidContactNameSource
import com.notifilter.anonymize.ContactNameSource
import com.notifilter.anonymize.LayeredAnonymizer
import com.notifilter.anonymize.SensitiveApps
import com.notifilter.classify.Classifier
import com.notifilter.classify.CompositeClassifier
import com.notifilter.classify.DefaultRuleSettingsSource
import com.notifilter.classify.KeywordLists
import com.notifilter.classify.KeywordsProvider
import com.notifilter.classify.RuleClassifier
import com.notifilter.classify.RuleSettingsSource
import com.notifilter.data.AppRuleDao
import com.notifilter.data.AppStatsDao
import com.notifilter.data.JournalDao
import com.notifilter.data.NotiFilterDatabase
import com.notifilter.pipeline.OwnPackage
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
        Room.databaseBuilder(context, NotiFilterDatabase::class.java, NotiFilterDatabase.NAME).build()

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

    /** Rules only for now; RemoteClassifier is wired in step 7. */
    @Provides @Singleton
    fun classifier(rules: RuleClassifier): Classifier = CompositeClassifier(rules)
}

@Module
@InstallIn(SingletonComponent::class)
abstract class BindingsModule {
    @Binds abstract fun anonymizer(impl: LayeredAnonymizer): Anonymizer
    @Binds abstract fun contactNames(impl: AndroidContactNameSource): ContactNameSource
    @Binds abstract fun ruleSettings(impl: DefaultRuleSettingsSource): RuleSettingsSource
}
