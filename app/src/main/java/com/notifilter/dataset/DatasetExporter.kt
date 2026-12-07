package com.notifilter.dataset

import com.notifilter.anonymize.LayeredAnonymizer
import com.notifilter.data.DatasetDao
import com.notifilter.data.DatasetRecord
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.OutputStream
import java.time.Clock
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import javax.inject.Inject
import kotlin.random.Random

/** One JSONL line; the field names and types are the DatasetRow schema of `.agents/contracts/openapi.yaml` (spec 10.2). */
@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class DatasetRow(
    val id: String,
    val app: String,
    @SerialName("app_label") val appLabel: String,
    val category: String?,
    val channel: String?,
    val title: String,
    val text: String,
    @SerialName("posted_at") val postedAt: Long,
    val label: Int,
    @SerialName("label_source") val labelSource: String,
    val weight: Double,
    val duplicates: Int,
    @SerialName("rule_decision") val ruleDecision: String,
    @SerialName("schema_version") @EncodeDefault val schemaVersion: Int = SCHEMA_VERSION,
) {
    companion object {
        const val SCHEMA_VERSION = 1

        fun from(record: DatasetRecord, label: ResolvedLabel) = DatasetRow(
            id = record.id,
            app = record.packageName,
            appLabel = record.appLabel,
            category = record.category,
            channel = LayeredAnonymizer.safeChannel(record.channelId),
            title = record.anonTitle,
            text = record.anonText,
            postedAt = record.postedAt,
            label = label.label,
            labelSource = label.source,
            weight = label.weight,
            duplicates = record.duplicates,
            ruleDecision = record.ruleDecision,
        )
    }
}

/** Spec 7.5. The two "include" options are off by default and need a warning in the UI. */
data class ExportOptions(
    /** "Лише розмічені вручну". When false, rule and behaviour labels are exported too. */
    val manualOnly: Boolean = true,
    val includeSensitive: Boolean = false,
    val includeUnsafe: Boolean = false,
)

class DatasetExporter @Inject constructor(
    private val dao: DatasetDao,
    private val clock: Clock,
) {
    /** Rows in posting order. Label priority is manual > rule > behaviour ([LabelResolver]); unlabeled records are skipped. */
    suspend fun rows(options: ExportOptions = ExportOptions()): List<DatasetRow> =
        dao.getAll().mapNotNull { r ->
            if (r.sensitive && !options.includeSensitive) return@mapNotNull null
            if (r.unsafe && !options.includeUnsafe) return@mapNotNull null
            if (options.manualOnly && r.manualLabel == null) return@mapNotNull null
            LabelResolver.resolve(r)?.let { DatasetRow.from(r, it) }
        }

    suspend fun count(options: ExportOptions = ExportOptions()): Int = rows(options).size

    /** Up to [PREVIEW_SIZE] random rows of what would be written, so the user sees what goes into the file. */
    suspend fun preview(options: ExportOptions = ExportOptions(), random: Random = Random.Default): List<DatasetRow> =
        rows(options).shuffled(random).take(PREVIEW_SIZE)

    /** Writes one JSON object per line (UTF-8, `\n`) and flushes; the caller closes the stream. Returns the row count. */
    suspend fun write(out: OutputStream, options: ExportOptions = ExportOptions()): Int {
        val rows = rows(options)
        val writer = out.bufferedWriter(Charsets.UTF_8)
        rows.forEach {
            writer.write(json.encodeToString(DatasetRow.serializer(), it))
            writer.write("\n")
        }
        writer.flush()
        return rows.size
    }

    /** `notifilter_dataset_<yyyyMMdd_HHmm>.jsonl` in local time. */
    fun fileName(now: ZonedDateTime = ZonedDateTime.now(clock)): String =
        "notifilter_dataset_${now.format(FILE_TIME)}.jsonl"

    companion object {
        const val PREVIEW_SIZE = 5
        private val FILE_TIME = DateTimeFormatter.ofPattern("yyyyMMdd_HHmm")
        private val json = Json { encodeDefaults = true; explicitNulls = true }
    }
}
