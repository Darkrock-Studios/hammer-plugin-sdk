// Generated from api/operations.json by kotlin/codegen: regenerate rather than edit.
@file:Suppress("RedundantVisibilityModifier", "unused")

package hammer.ops

import hammer.Base64Bytes
import hammer.OperationEnumSerializer
import kotlin.Boolean
import kotlin.ByteArray
import kotlin.Int
import kotlin.Long
import kotlin.String
import kotlin.Suppress
import kotlin.collections.List
import kotlin.collections.Map
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement

/**
 * A value this kit doesn't know, from a later Hammer, reads as [Unknown].
 */
@Serializable(with = Access.Serializer::class)
public enum class Access(
	/**
	 * What Hammer calls it; empty for [Unknown].
	 */
	public val `value`: String,
) {
	Read("read"),
	Write("write"),
	Prose("prose"),
	Destructive("destructive"),
	Unknown(""),
	;

	internal object Serializer : OperationEnumSerializer<Access>("hammer.ops.Access", Access.entries, Access.Unknown, { it.value })
}

@Serializable
public data class AccountStatus(
	public val server: String? = null,
	public val ssl: Boolean? = null,
	public val email: String? = null,
	public val loggedIn: Boolean = false,
	/**
	 * Null unless checked.
	 */
	public val tokenValid: Boolean? = null,
)

@Serializable
public data class Activity(
	public val days: List<DayWords> = emptyList(),
	/**
	 * Lifetime totals, not limited to the range.
	 */
	public val devices: List<DeviceWords> = emptyList(),
)

@Serializable
public data class Appearance(
	public val entryId: Int = 0,
	public val name: String = "",
	public val type: EntryKind = EntryKind.Person,
	public val sceneCount: Int = 0,
)

@Serializable
public data class ArchivedScene(
	public val id: Int = 0,
	public val name: String = "",
)

@Serializable
public data class ArchivedScenes(
	public val scenes: List<ArchivedScene> = emptyList(),
)

@Serializable
public data class Backup(
	/**
	 * An ISO 8601 instant, such as `2026-03-01T09:30:00Z`.
	 */
	public val date: String = "",
)

@Serializable
public data class Backups(
	public val backups: List<Backup> = emptyList(),
)

/**
 * A value this kit doesn't know, from a later Hammer, reads as [Unknown].
 */
@Serializable(with = BytesSide.Serializer::class)
public enum class BytesSide(
	/**
	 * What Hammer calls it; empty for [Unknown].
	 */
	public val `value`: String,
) {
	Input("input"),
	Output("output"),
	Unknown(""),
	;

	internal object Serializer : OperationEnumSerializer<BytesSide>("hammer.ops.BytesSide", BytesSide.entries, BytesSide.Unknown, { it.value })
}

/**
 * A value this kit doesn't know, from a later Hammer, reads as [Unknown].
 */
@Serializable(with = Cadence.Serializer::class)
public enum class Cadence(
	/**
	 * What Hammer calls it; empty for [Unknown].
	 */
	public val `value`: String,
) {
	Day("day"),
	Week("week"),
	Unknown(""),
	;

	internal object Serializer : OperationEnumSerializer<Cadence>("hammer.ops.Cadence", Cadence.entries, Cadence.Unknown, { it.value })
}

@Serializable
public data class CalendarDto(
	public val preset: CalendarPresetDto = CalendarPresetDto.Story,
	/**
	 * What year 0 of a story calendar is called, such as "The Fall".
	 */
	public val epochName: String? = null,
	/**
	 * Story calendar only: the coarsest unit dates use, so a one-day story can run in hours.
	 */
	public val coarsestUnit: String? = null,
)

/**
 * A value this kit doesn't know, from a later Hammer, reads as [Unknown].
 */
@Serializable(with = CalendarPresetDto.Serializer::class)
public enum class CalendarPresetDto(
	/**
	 * What Hammer calls it; empty for [Unknown].
	 */
	public val `value`: String,
) {
	Story("story"),
	Gregorian("gregorian"),
	Unknown(""),
	;

	internal object Serializer : OperationEnumSerializer<CalendarPresetDto>("hammer.ops.CalendarPresetDto", CalendarPresetDto.entries, CalendarPresetDto.Unknown, { it.value })
}

@Serializable
public data class ChapterWords(
	public val id: Int = 0,
	public val name: String = "",
	public val words: Int = 0,
)

@Serializable
public data class DayWords(
	/**
	 * An ISO 8601 date, such as `2026-03-01`.
	 */
	public val date: String = "",
	public val words: Int = 0,
)

@Serializable
public data class DeviceWords(
	public val device: String = "",
	public val words: Int = 0,
)

@Serializable
public data class DraftApplied(
	public val sceneId: Int = 0,
	/**
	 * The draft holding the text it replaced; null when the text was unchanged.
	 */
	public val previousDraftId: Int? = null,
	public val wordCount: Int = 0,
)

@Serializable
public data class DraftInfo(
	public val id: Int = 0,
	public val name: String = "",
	/**
	 * An ISO 8601 instant, such as `2026-03-01T09:30:00Z`.
	 */
	public val created: String = "",
)

@Serializable
public data class DraftText(
	public val id: Int = 0,
	public val sceneId: Int = 0,
	public val name: String = "",
	/**
	 * An ISO 8601 instant, such as `2026-03-01T09:30:00Z`.
	 */
	public val created: String = "",
	public val markdown: String = "",
)

@Serializable
public data class Drafts(
	public val drafts: List<DraftInfo> = emptyList(),
)

/**
 * A value this kit doesn't know, from a later Hammer, reads as [Unknown].
 */
@Serializable(with = EntityKind.Serializer::class)
public enum class EntityKind(
	/**
	 * What Hammer calls it; empty for [Unknown].
	 */
	public val `value`: String,
) {
	Scene("scene"),
	Note("note"),
	Entry("entry"),
	Timeline("timeline"),
	Unknown(""),
	;

	internal object Serializer : OperationEnumSerializer<EntityKind>("hammer.ops.EntityKind", EntityKind.entries, EntityKind.Unknown, { it.value })
}

@Serializable
public data class Entries(
	public val entries: List<EntrySummary> = emptyList(),
)

@Serializable
public data class Entry(
	public val id: Int = 0,
	public val name: String = "",
	public val type: EntryKind = EntryKind.Person,
	public val text: String = "",
	public val tags: List<String> = emptyList(),
	public val aliases: List<String> = emptyList(),
	public val hasImage: Boolean = false,
	/**
	 * Image ids in order, primary first. An id can name an image no longer in the project.
	 */
	public val images: List<Int>? = null,
	/**
	 * Scene ids whose references to this entry have been confirmed.
	 */
	public val referencedBy: List<Int> = emptyList(),
)

@Serializable
public data class EntryCount(
	public val type: EntryKind = EntryKind.Person,
	public val count: Int = 0,
)

@Serializable
public data class EntryImageSummary(
	public val id: Int = 0,
	public val name: String = "",
	/**
	 * One of [ImageFormat.ALLOWED_EXTENSIONS].
	 */
	public val extension: String = "",
)

@Serializable
public data class EntryImages(
	public val images: List<EntryImageSummary> = emptyList(),
)

/**
 * A value this kit doesn't know, from a later Hammer, reads as [Unknown].
 */
@Serializable(with = EntryKind.Serializer::class)
public enum class EntryKind(
	/**
	 * What Hammer calls it; empty for [Unknown].
	 */
	public val `value`: String,
) {
	Person("person"),
	Place("place"),
	Thing("thing"),
	Event("event"),
	Idea("idea"),
	Unknown(""),
	;

	internal object Serializer : OperationEnumSerializer<EntryKind>("hammer.ops.EntryKind", EntryKind.entries, EntryKind.Unknown, { it.value })
}

@Serializable
public data class EntrySummary(
	public val id: Int = 0,
	public val name: String = "",
	public val type: EntryKind = EntryKind.Person,
	/**
	 * Other names the entry goes by.
	 */
	public val aliases: List<String>? = null,
)

@Serializable
public data class EvenSpacingDto(
	/**
	 * The calendar unit to step by, such as "day".
	 */
	public val unit: String = "",
	public val step: Long? = null,
	/**
	 * The first event's date, such as {"year": 97}.
	 */
	public val origin: Map<String, Long> = emptyMap(),
)

@Serializable
public data class ExportFormat(
	public val id: String = "",
	public val fileExtension: String = "",
	public val mimeType: String = "",
)

@Serializable
public data class ExportFormats(
	public val formats: List<ExportFormat> = emptyList(),
)

@Serializable
public data class ExportedFile(
	public val fileName: String = "",
	public val mimeType: String = "",
	@Serializable(with = Base64Bytes::class)
	public val content: ByteArray = byteArrayOf(),
)

@Serializable
public data class Idea(
	public val id: String = "",
	public val title: String? = null,
	public val content: String = "",
	public val tags: List<String> = emptyList(),
	/**
	 * An ISO 8601 instant, such as `2026-03-01T09:30:00Z`.
	 */
	public val created: String = "",
	/**
	 * An ISO 8601 instant, such as `2026-03-01T09:30:00Z`.
	 */
	public val updated: String = "",
	/**
	 * An ISO 8601 instant, such as `2026-03-01T09:30:00Z`.
	 */
	public val promoted: String? = null,
	/**
	 * An ISO 8601 instant, such as `2026-03-01T09:30:00Z`.
	 */
	public val archived: String? = null,
)

@Serializable
public data class Ideas(
	public val ideas: List<Idea> = emptyList(),
)

@Serializable
public data class ImageContent(
	public val id: Int = 0,
	public val name: String = "",
	public val extension: String = "",
	@Serializable(with = Base64Bytes::class)
	public val content: ByteArray = byteArrayOf(),
)

@Serializable
public data class ImageDeleted(
	public val id: Int = 0,
	public val name: String = "",
	public val extension: String = "",
	/**
	 * Everything the image was taken out of before it was deleted.
	 */
	public val removedFrom: List<ImageUser> = emptyList(),
)

@Serializable
public data class ImageSummary(
	public val id: Int = 0,
	public val name: String = "",
	/**
	 * One of [ImageFormat.ALLOWED_EXTENSIONS].
	 */
	public val extension: String = "",
	/**
	 * Whether an entry or a text in the project uses the image.
	 */
	public val inUse: Boolean = false,
)

@Serializable
public data class ImageUser(
	public val kind: ImageUserKind = ImageUserKind.Scene,
	/**
	 * Null for [ImageUserKind.Cover], which is not an entity.
	 */
	public val id: Int? = null,
)

/**
 * A value this kit doesn't know, from a later Hammer, reads as [Unknown].
 */
@Serializable(with = ImageUserKind.Serializer::class)
public enum class ImageUserKind(
	/**
	 * What Hammer calls it; empty for [Unknown].
	 */
	public val `value`: String,
) {
	Scene("scene"),
	Note("note"),
	Timeline("timeline"),
	Entry("entry"),
	Draft("draft"),
	Image("image"),
	Cover("cover"),
	Unknown(""),
	;

	internal object Serializer : OperationEnumSerializer<ImageUserKind>("hammer.ops.ImageUserKind", ImageUserKind.entries, ImageUserKind.Unknown, { it.value })
}

@Serializable
public data class Images(
	public val images: List<ImageSummary> = emptyList(),
)

/**
 * A value this kit doesn't know, from a later Hammer, reads as [Unknown].
 */
@Serializable(with = ImportFileFormat.Serializer::class)
public enum class ImportFileFormat(
	/**
	 * What Hammer calls it; empty for [Unknown].
	 */
	public val `value`: String,
) {
	Markdown("markdown"),
	Rtf("rtf"),
	Unknown(""),
	;

	internal object Serializer : OperationEnumSerializer<ImportFileFormat>("hammer.ops.ImportFileFormat", ImportFileFormat.entries, ImportFileFormat.Unknown, { it.value })
}

/**
 * A value this kit doesn't know, from a later Hammer, reads as [Unknown].
 */
@Serializable(with = MarkdownSplit.Serializer::class)
public enum class MarkdownSplit(
	/**
	 * What Hammer calls it; empty for [Unknown].
	 */
	public val `value`: String,
) {
	Auto("auto"),
	H1("h1"),
	H2("h2"),
	Pattern("pattern"),
	Unknown(""),
	;

	internal object Serializer : OperationEnumSerializer<MarkdownSplit>("hammer.ops.MarkdownSplit", MarkdownSplit.entries, MarkdownSplit.Unknown, { it.value })
}

@Serializable
public data class Note(
	public val id: Int = 0,
	/**
	 * An ISO 8601 instant, such as `2026-03-01T09:30:00Z`.
	 */
	public val created: String = "",
	public val tags: List<String> = emptyList(),
	public val content: String = "",
)

@Serializable
public data class Notes(
	public val notes: List<Note> = emptyList(),
)

@Serializable
public data class OperationDescriptor(
	public val name: String = "",
	public val description: String = "",
	public val access: Access = Access.Read,
	public val scope: OperationScope = OperationScope.Content,
	public val input: Map<String, JsonElement> = emptyMap(),
	public val output: Map<String, JsonElement> = emptyMap(),
	/**
	 * The side whose `content` a plugin sends or gets raw, after the dispatch message; left out for neither.
	 */
	public val bytes: BytesSide? = null,
)

@Serializable
public data class OperationList(
	public val operations: List<OperationDescriptor> = emptyList(),
)

/**
 * A value this kit doesn't know, from a later Hammer, reads as [Unknown].
 */
@Serializable(with = OperationScope.Serializer::class)
public enum class OperationScope(
	/**
	 * What Hammer calls it; empty for [Unknown].
	 */
	public val `value`: String,
) {
	Content("content"),
	Account("account"),
	Plugins("plugins"),
	Unknown(""),
	;

	internal object Serializer : OperationEnumSerializer<OperationScope>("hammer.ops.OperationScope", OperationScope.entries, OperationScope.Unknown, { it.value })
}

@Serializable
public data class PagedScene(
	public val id: Int = 0,
	public val name: String = "",
	/**
	 * Names of the groups containing the scene, outermost first.
	 */
	public val path: List<String> = emptyList(),
	public val markdown: String = "",
	public val wordCount: Int = 0,
	public val meta: SceneMeta = SceneMeta(),
)

@Serializable
public data class PluginList(
	public val plugins: List<PluginSummary> = emptyList(),
)

@Serializable
public data class PluginSummary(
	public val id: String = "",
	/**
	 * Null, as are [version] and [description], when its package can no longer be read.
	 */
	public val name: String? = null,
	public val version: String? = null,
	public val description: String? = null,
	public val enabled: Boolean = false,
	/**
	 * The operations it may use.
	 */
	public val operations: List<String>? = null,
	/**
	 * Hosts it may send what the user writes to.
	 */
	public val http: List<String>? = null,
	/**
	 * The setting holding an address it may also send what the user writes to.
	 */
	public val userHostSetting: String? = null,
)

@Serializable
public data class ProjectImported(
	public val name: String = "",
	public val scenes: Int = 0,
)

@Serializable
public data class ProjectInfo(
	public val name: String = "",
	public val projectId: String = "",
	/**
	 * An ISO 8601 instant, such as `2026-03-01T09:30:00Z`.
	 */
	public val created: String? = null,
	/**
	 * An ISO 8601 instant, such as `2026-03-01T09:30:00Z`.
	 */
	public val lastAccessed: String? = null,
	public val authorName: String? = null,
	public val language: String? = null,
	public val tags: List<String> = emptyList(),
	public val wordCountGoal: WordGoal? = null,
	public val wordCount: Int? = null,
	public val sceneCount: Int? = null,
	/**
	 * An ISO 8601 instant, such as `2026-03-01T09:30:00Z`.
	 */
	public val lastEdited: String? = null,
)

@Serializable
public data class ProjectList(
	public val projects: List<ProjectSummary> = emptyList(),
)

@Serializable
public data class ProjectName(
	public val name: String = "",
)

@Serializable
public data class ProjectStats(
	public val totalWords: Int = 0,
	public val sceneCount: Int = 0,
	/**
	 * Top-level scenes and groups, in story order.
	 */
	public val chapters: List<ChapterWords> = emptyList(),
	public val longestScene: SceneWords? = null,
	public val shortestSceneWords: Int = 0,
	public val medianSceneWords: Int = 0,
	public val noteCount: Int = 0,
	public val timelineEventCount: Int = 0,
	public val entryCounts: List<EntryCount> = emptyList(),
	/**
	 * People appearing in the most scenes.
	 */
	public val topAppearances: List<Appearance> = emptyList(),
	public val wordCountGoal: WordGoal? = null,
	/**
	 * An ISO 8601 instant, such as `2026-03-01T09:30:00Z`.
	 */
	public val lastEdited: String? = null,
	public val lastEditedScene: SceneRef? = null,
)

@Serializable
public data class ProjectSummary(
	public val name: String = "",
	public val projectId: String = "",
	/**
	 * From the statistics cache; null until statistics are first calculated.
	 */
	public val wordCount: Int? = null,
	/**
	 * Null when the project's metadata can't be read. An ISO 8601 instant, such as `2026-03-01T09:30:00Z`.
	 */
	public val created: String? = null,
	/**
	 * An ISO 8601 instant, such as `2026-03-01T09:30:00Z`.
	 */
	public val lastAccessed: String? = null,
	/**
	 * An ISO 8601 instant, such as `2026-03-01T09:30:00Z`.
	 */
	public val lastEdited: String? = null,
)

@Serializable
public data class ProjectSyncStatus(
	public val name: String = "",
	/**
	 * True once the project has synced.
	 */
	public val linked: Boolean = false,
	/**
	 * Null when never synced. An ISO 8601 instant, such as `2026-03-01T09:30:00Z`.
	 */
	public val lastSync: String? = null,
	public val pendingChanges: Int = 0,
)

/**
 * A value this kit doesn't know, from a later Hammer, reads as [Unknown].
 */
@Serializable(with = RtfSplit.Serializer::class)
public enum class RtfSplit(
	/**
	 * What Hammer calls it; empty for [Unknown].
	 */
	public val `value`: String,
) {
	Formatting("formatting"),
	Pattern("pattern"),
	Single("single"),
	Unknown(""),
	;

	internal object Serializer : OperationEnumSerializer<RtfSplit>("hammer.ops.RtfSplit", RtfSplit.entries, RtfSplit.Unknown, { it.value })
}

@Serializable
public data class SceneItemRef(
	public val id: Int = 0,
	public val name: String = "",
	public val kind: SceneKind = SceneKind.Scene,
)

/**
 * A value this kit doesn't know, from a later Hammer, reads as [Unknown].
 */
@Serializable(with = SceneKind.Serializer::class)
public enum class SceneKind(
	/**
	 * What Hammer calls it; empty for [Unknown].
	 */
	public val `value`: String,
) {
	Scene("scene"),
	Group("group"),
	Unknown(""),
	;

	internal object Serializer : OperationEnumSerializer<SceneKind>("hammer.ops.SceneKind", SceneKind.entries, SceneKind.Unknown, { it.value })
}

@Serializable
public data class SceneMeta(
	public val outline: String = "",
	public val notes: String = "",
	public val tags: List<String> = emptyList(),
	public val currentDraft: String = "",
	/**
	 * An ISO 8601 instant, such as `2026-03-01T09:30:00Z`.
	 */
	public val created: String? = null,
	/**
	 * An ISO 8601 instant, such as `2026-03-01T09:30:00Z`.
	 */
	public val lastEdited: String? = null,
	/**
	 * Entry ids confirmed as in the scene.
	 */
	public val references: List<Int> = emptyList(),
	/**
	 * Entry ids the writer dismissed, which name matching no longer adds.
	 */
	public val dismissedReferences: List<Int> = emptyList(),
)

@Serializable
public data class SceneNode(
	public val id: Int = 0,
	public val name: String = "",
	public val kind: SceneKind = SceneKind.Scene,
	public val wordCount: Int = 0,
	public val children: List<SceneNode> = emptyList(),
)

@Serializable
public data class ScenePage(
	public val scenes: List<PagedScene> = emptyList(),
	/**
	 * The last scene's id when more follow, to pass as after; null on the last page.
	 */
	public val next: Int? = null,
)

@Serializable
public data class SceneRef(
	public val id: Int = 0,
	public val name: String = "",
)

@Serializable
public data class SceneText(
	public val id: Int = 0,
	public val name: String = "",
	public val archived: Boolean = false,
	public val markdown: String = "",
	public val wordCount: Int = 0,
	public val meta: SceneMeta = SceneMeta(),
)

@Serializable
public data class SceneTree(
	public val nodes: List<SceneNode> = emptyList(),
)

@Serializable
public data class SceneWordCount(
	public val wordCount: Int = 0,
)

@Serializable
public data class SceneWords(
	public val id: Int = 0,
	public val name: String = "",
	public val words: Int = 0,
)

@Serializable
public data class SceneWriteResult(
	/**
	 * The new draft, in draft mode.
	 */
	public val draftId: Int? = null,
	/**
	 * In live mode, the draft holding the text it replaced; null when the text was unchanged.
	 */
	public val previousDraftId: Int? = null,
	public val wordCount: Int = 0,
)

/**
 * A value this kit doesn't know, from a later Hammer, reads as [Unknown].
 */
@Serializable(with = SearchFilter.Serializer::class)
public enum class SearchFilter(
	/**
	 * What Hammer calls it; empty for [Unknown].
	 */
	public val `value`: String,
) {
	All("all"),
	Scenes("scenes"),
	Notes("notes"),
	Encyclopedia("encyclopedia"),
	Timeline("timeline"),
	Unknown(""),
	;

	internal object Serializer : OperationEnumSerializer<SearchFilter>("hammer.ops.SearchFilter", SearchFilter.entries, SearchFilter.Unknown, { it.value })
}

@Serializable
public data class SearchHit(
	public val kind: EntityKind = EntityKind.Scene,
	public val id: Int = 0,
	public val title: String = "",
	public val snippet: String = "",
	/**
	 * The match's range within [snippet].
	 */
	public val matchStart: Int = 0,
	public val matchEnd: Int = 0,
)

@Serializable
public data class SearchResults(
	public val results: List<SearchHit> = emptyList(),
)

@Serializable
public data class Session(
	public val device: String = "",
	/**
	 * An ISO 8601 instant, such as `2026-03-01T09:30:00Z`.
	 */
	public val startedAt: String = "",
	/**
	 * An ISO 8601 instant, such as `2026-03-01T09:30:00Z`.
	 */
	public val endedAt: String = "",
	public val words: Int = 0,
)

@Serializable
public data class Sessions(
	public val sessions: List<Session> = emptyList(),
)

@Serializable
public data class SyncStatus(
	public val projects: List<ProjectSyncStatus> = emptyList(),
)

@Serializable
public data class TagCount(
	public val tag: String = "",
	public val count: Int = 0,
)

@Serializable
public data class TaggedEntities(
	public val entities: List<TaggedEntity> = emptyList(),
)

@Serializable
public data class TaggedEntity(
	public val kind: EntityKind = EntityKind.Scene,
	public val id: Int = 0,
)

@Serializable
public data class Tags(
	public val tags: List<TagCount> = emptyList(),
)

@Serializable
public data class Timeline(
	public val events: List<TimelineEntry> = emptyList(),
)

@Serializable
public data class TimelineDefDeleted(
	/**
	 * The deleted timeline's id.
	 */
	public val timeline: String = "",
	/**
	 * How many events were on it, deleted with it.
	 */
	public val deletedEvents: Int = 0,
)

@Serializable
public data class TimelineDefDto(
	/**
	 * Stable id; the main timeline is "main".
	 */
	public val id: String = "",
	public val name: String = "",
	public val mode: TimelineModeDto = TimelineModeDto.Manual,
	/**
	 * The calendar dates are on; null until one is chosen.
	 */
	public val calendar: CalendarDto? = null,
	/**
	 * Lanes in the order they are drawn; lanes in use but not listed follow alphabetically.
	 */
	public val laneOrder: List<String> = emptyList(),
)

@Serializable
public data class TimelineEntry(
	public val id: Int = 0,
	/**
	 * Manual position. A dated timeline orders by start date and uses this only to break ties.
	 */
	public val order: Int = 0,
	/**
	 * Deprecated alias of label, always equal to it.
	 */
	public val date: String? = null,
	/**
	 * A plain event's markdown; always empty for a placement.
	 */
	public val content: String = "",
	/**
	 * A plain event's tags; always empty for a placement.
	 */
	public val tags: List<String> = emptyList(),
	/**
	 * A plain event, or the placement of an encyclopedia entry or a scene.
	 */
	public val kind: TimelineKindDto? = null,
	/**
	 * The placed entry or scene id; null for a plain event.
	 */
	public val subject: Int? = null,
	/**
	 * A plain event's own title.
	 */
	public val title: String? = null,
	/**
	 * Free-text "when" a manual timeline shows, such as "Day 3" or "Spring, 1802".
	 */
	public val label: String? = null,
	/**
	 * The name to show: the subject's name, else the title, the content's first line, or the cached title.
	 */
	public val displayTitle: String? = null,
	/**
	 * The lane it runs in; null for none.
	 */
	public val lane: String? = null,
	/**
	 * A turning point, marked across every lane.
	 */
	public val milestone: Boolean? = null,
	/**
	 * When it starts on the timeline's calendar, as filled units such as {"year": 97, "day": 210}.
	 */
	public val start: Map<String, Long>? = null,
	/**
	 * When it ends, in the same form as start; null for a moment.
	 */
	public val end: Map<String, Long>? = null,
	/**
	 * Scene and entry ids a plain event refers to.
	 */
	public val references: List<Int>? = null,
	/**
	 * A placement's subject name when last seen, kept in case the subject is deleted.
	 */
	public val cachedTitle: String? = null,
	/**
	 * The id of the timeline it is on, "main" for the main one; a straggler keeps its deleted timeline's.
	 */
	public val timeline: String? = null,
)

/**
 * A value this kit doesn't know, from a later Hammer, reads as [Unknown].
 */
@Serializable(with = TimelineKindDto.Serializer::class)
public enum class TimelineKindDto(
	/**
	 * What Hammer calls it; empty for [Unknown].
	 */
	public val `value`: String,
) {
	Event("event"),
	Entry("entry"),
	Scene("scene"),
	Unknown(""),
	;

	internal object Serializer : OperationEnumSerializer<TimelineKindDto>("hammer.ops.TimelineKindDto", TimelineKindDto.entries, TimelineKindDto.Unknown, { it.value })
}

/**
 * A value this kit doesn't know, from a later Hammer, reads as [Unknown].
 */
@Serializable(with = TimelineModeDto.Serializer::class)
public enum class TimelineModeDto(
	/**
	 * What Hammer calls it; empty for [Unknown].
	 */
	public val `value`: String,
) {
	Manual("manual"),
	Dated("dated"),
	Unknown(""),
	;

	internal object Serializer : OperationEnumSerializer<TimelineModeDto>("hammer.ops.TimelineModeDto", TimelineModeDto.entries, TimelineModeDto.Unknown, { it.value })
}

@Serializable
public data class TimelineSettings(
	/**
	 * The project's timelines: main first, then the others in the order they were made.
	 */
	public val timelines: List<TimelineDefDto> = emptyList(),
	/**
	 * Events whose timeline was deleted, such as one made offline before a sync; timeline.list orphaned lists them.
	 */
	public val orphaned: Int? = null,
)

@Serializable
public data class WordGoal(
	public val cadence: Cadence = Cadence.Day,
	public val count: Int = 0,
)

/**
 * A value this kit doesn't know, from a later Hammer, reads as [Unknown].
 */
@Serializable(with = WriteMode.Serializer::class)
public enum class WriteMode(
	/**
	 * What Hammer calls it; empty for [Unknown].
	 */
	public val `value`: String,
) {
	Draft("draft"),
	Live("live"),
	Unknown(""),
	;

	internal object Serializer : OperationEnumSerializer<WriteMode>("hammer.ops.WriteMode", WriteMode.entries, WriteMode.Unknown, { it.value })
}
