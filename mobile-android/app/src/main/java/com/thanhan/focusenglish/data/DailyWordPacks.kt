package com.thanhan.focusenglish.data

import kotlinx.serialization.Serializable
import uniffi.core.VocabItem
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@Serializable
data class DailyWordSeed(
    val slug: String,
    val word: String,
    val phonetic: String,
    val meaning: String,
    val example: String
)

@Serializable
data class DailyWordPack(
    val dateKey: String,
    val theme: String,
    val source: String,
    val words: List<DailyWordSeed>
)

/**
 * Provides daily curated English vocabulary packs (5 words/day) with:
 * - Zero-cost offline deterministic rotation (70 curated practical/IELTS words across 14 themes).
 * - Optional 1-read/day override from Firestore `daily_packs/{YYYY-MM-DD}`.
 * - Stable deterministic IDs (`daily-{dateKey}-{slug}`) so re-importing never duplicates records.
 */
object DailyWordPacks {

    private val dateFormatter: DateTimeFormatter = DateTimeFormatter.ISO_LOCAL_DATE

    fun todayDateKey(zoneId: ZoneId = ZoneId.systemDefault()): String =
        LocalDate.now(zoneId).format(dateFormatter)

    fun offlinePackForDate(dateKey: String): DailyWordPack {
        val parsed = runCatching { LocalDate.parse(dateKey, dateFormatter) }
            .getOrElse { LocalDate.now() }
        val index = Math.floorMod(parsed.toEpochDay(), curatedPacks.size.toLong()).toInt()
        val template = curatedPacks[index]
        return DailyWordPack(
            dateKey = dateKey,
            theme = template.theme,
            source = "Kho offline hằng ngày",
            words = template.words
        )
    }

    fun allTopicPacks(): List<DailyWordPack> =
        curatedPacks.mapIndexed { idx, template ->
            DailyWordPack(
                dateKey = "topic-%02d".format(idx + 1),
                theme = "${idx + 1}/${curatedPacks.size}: ${template.theme}",
                source = "Thư viện 14 chủ đề",
                words = template.words
            )
        }

    fun toVocabItems(pack: DailyWordPack, nowEpochSeconds: Long): List<VocabItem> {
        val ts = nowEpochSeconds.coerceAtLeast(0L)
        return pack.words.map { seed ->
            VocabItem(
                id = buildVocabId(pack.dateKey, seed.slug),
                word = seed.word.trim().take(FirestoreSchemaConstraints.MAX_WORD_LENGTH),
                phonetic = seed.phonetic.trim().take(FirestoreSchemaConstraints.MAX_PHONETIC_LENGTH),
                meaning = seed.meaning.trim().take(FirestoreSchemaConstraints.MAX_MEANING_LENGTH),
                example = seed.example.trim().take(FirestoreSchemaConstraints.MAX_EXAMPLE_LENGTH),
                nextReviewTs = ts,
                intervalDays = 1,
                updatedAt = ts,
                isDeleted = false
            )
        }
    }

    fun buildVocabId(dateKey: String, slug: String): String =
        "daily-$dateKey-$slug".take(FirestoreSchemaConstraints.MAX_ID_LENGTH)

    private data class PackTemplate(
        val theme: String,
        val words: List<DailyWordSeed>
    )

    private val curatedPacks: List<PackTemplate> = listOf(
        PackTemplate(
            theme = "Vượt trì hoãn & Bắt đầu hành động",
            words = listOf(
                DailyWordSeed("momentum", "momentum", "/məʊˈmentəm/", "đà tiến triển", "A five-minute step builds real momentum."),
                DailyWordSeed("procrastinate", "procrastinate", "/prəˈkræstɪneɪt/", "trì hoãn", "Break the task down so you do not procrastinate."),
                DailyWordSeed("tackle", "tackle", "/ˈtækl/", "giải quyết, bắt tay vào làm", "Let us tackle the hardest paragraph first."),
                DailyWordSeed("consistent", "consistent", "/kənˈsɪstənt/", "kiên trì, đều đặn", "Consistent short sessions beat rare marathons."),
                DailyWordSeed("milestone", "milestone", "/ˈmaɪlstəʊn/", "cột mốc quan trọng", "Finishing this outline is our first milestone today.")
            )
        ),
        PackTemplate(
            theme = "Tập trung sâu & Quản lý chú ý",
            words = listOf(
                DailyWordSeed("distraction", "distraction", "/dɪˈstrækʃn/", "sự xao nhãng", "Silence notifications to remove every distraction."),
                DailyWordSeed("immerse", "immerse", "/ɪˈmɜːs/", "đắm mình vào", "Immerse yourself in English for ten minutes."),
                DailyWordSeed("priority", "priority", "/praɪˈɒrəti/", "ưu tiên hàng đầu", "Speaking practice is my top priority today."),
                DailyWordSeed("deliberate", "deliberate", "/dɪˈlɪbərət/", "có chủ đích", "Deliberate practice improves pronunciation faster."),
                DailyWordSeed("sustain", "sustain", "/səˈsteɪn/", "duy trì bền vững", "Short breaks help sustain mental energy.")
            )
        ),
        PackTemplate(
            theme = "Giao tiếp công việc & Họp nhóm",
            words = listOf(
                DailyWordSeed("clarify", "clarify", "/ˈklærəfaɪ/", "làm rõ", "Could you clarify the deadline for this report?"),
                DailyWordSeed("align", "align", "/əˈlaɪn/", "thống nhất, đồng bộ", "Let us align on the next action items."),
                DailyWordSeed("concise", "concise", "/kənˈsaɪs/", "ngắn gọn, súc tích", "Keep your status update clear and concise."),
                DailyWordSeed("feasible", "feasible", "/ˈfiːzəbl/", "khả thi", "Shipping a smaller prototype is more feasible."),
                DailyWordSeed("follow-up", "follow up", "/ˈfɒləʊ ʌp/", "theo sát, phản hồi tiếp", "I will follow up with the notes this afternoon.")
            )
        ),
        PackTemplate(
            theme = "IELTS Academic — Tư duy & Phân tích",
            words = listOf(
                DailyWordSeed("significant", "significant", "/sɪɡˈnɪfɪkənt/", "đáng kể", "There was a significant improvement in fluency."),
                DailyWordSeed("contrast", "contrast", "/ˈkɒntrɑːst/", "sự tương phản", "In contrast, passive reading builds less recall."),
                DailyWordSeed("underlying", "underlying", "/ˌʌndəˈlaɪɪŋ/", "cốt lõi, tiềm ẩn", "Fear of failure is often the underlying cause."),
                DailyWordSeed("contribute", "contribute", "/kənˈtrɪbjuːt/", "góp phần", "Daily recall exercises contribute to memory."),
                DailyWordSeed("evaluate", "evaluate", "/ɪˈvæljueɪt/", "đánh giá", "Review your recordings to evaluate progress.")
            )
        ),
        PackTemplate(
            theme = "Luyện nói tự tin & Trôi chảy",
            words = listOf(
                DailyWordSeed("articulate", "articulate", "/ɑːˈtɪkjəleɪt/", "diễn đạt rõ ràng", "Pause briefly so you can articulate each idea."),
                DailyWordSeed("hesitate", "hesitate", "/ˈhezɪteɪt/", "ngập ngừng, do dự", "Do not hesitate to speak even with simple words."),
                DailyWordSeed("intonation", "intonation", "/ˌɪntəˈneɪʃn/", "ngữ điệu", "Natural intonation makes your sentence engaging."),
                DailyWordSeed("fluent", "fluent", "/ˈfluːənt/", "trôi chảy, lưu loát", "Reading aloud daily helps you sound more fluent."),
                DailyWordSeed("rephrase", "rephrase", "/ˌriːˈfreɪz/", "diễn đạt lại cách khác", "If stuck, rephrase the thought in simpler terms.")
            )
        ),
        PackTemplate(
            theme = "Thói quen & Kỷ luật nhẹ nhàng",
            words = listOf(
                DailyWordSeed("cue", "cue", "/kjuː/", "tín hiệu gợi nhắc", "A morning coffee can cue your five-minute review."),
                DailyWordSeed("friction", "friction", "/ˈfrɪkʃn/", "lực cản, sự rườm rà", "Reduce friction by opening the deck right away."),
                DailyWordSeed("incremental", "incremental", "/ˌɪŋkrəˈmentl/", "từng bước nhỏ", "Incremental gains compound over thirty days."),
                DailyWordSeed("resilient", "resilient", "/rɪˈzɪliənt/", "bền bỉ, nhanh hồi phục", "Stay resilient even if you miss one session."),
                DailyWordSeed("rewarding", "rewarding", "/rɪˈwɔːdɪŋ/", "đáng giá, tạo cảm hứng", "Checking off a small chunk feels rewarding.")
            )
        ),
        PackTemplate(
            theme = "Công nghệ & Sản phẩm số",
            words = listOf(
                DailyWordSeed("iterate", "iterate", "/ˈɪtəreɪt/", "cải tiến lặp lại", "We iterate quickly based on user feedback."),
                DailyWordSeed("streamline", "streamline", "/ˈstriːmlaɪn/", "tinh gọn quy trình", "This tool helps streamline daily vocabulary sync."),
                DailyWordSeed("reliable", "reliable", "/rɪˈlaɪəbl/", "đáng tin cậy", "Offline storage keeps the timer reliable."),
                DailyWordSeed("bottleneck", "bottleneck", "/ˈbɒtlnek/", "điểm nghẽn", "Unclear goals are the main bottleneck."),
                DailyWordSeed("deploy", "deploy", "/dɪˈplɔɪ/", "triển khai", "We deploy security rules before releasing the app.")
            )
        ),
        PackTemplate(
            theme = "Đọc hiểu & Tổng hợp thông tin",
            words = listOf(
                DailyWordSeed("skim", "skim", "/skɪm/", "đọc lướt lấy ý chính", "Skim the headings before reading every line."),
                DailyWordSeed("summarize", "summarize", "/ˈsʌməraɪz/", "tóm tắt", "Summarize each paragraph in one short phrase."),
                DailyWordSeed("infer", "infer", "/ɪnˈfɜː/", "suy luận", "You can infer the meaning from context clues."),
                DailyWordSeed("relevant", "relevant", "/ˈreləvənt/", "liên quan, sát đề", "Focus only on the most relevant examples."),
                DailyWordSeed("retain", "retain", "/rɪˈteɪn/", "ghi nhớ lâu", "Active recall helps you retain new vocabulary.")
            )
        ),
        PackTemplate(
            theme = "Viết học thuật & Thuyết phục",
            words = listOf(
                DailyWordSeed("coherent", "coherent", "/kəʊˈhɪərənt/", "mạch lạc, gắn kết", "Link your points to form a coherent argument."),
                DailyWordSeed("evidence", "evidence", "/ˈevɪdəns/", "bằng chứng", "Support every claim with concrete evidence."),
                DailyWordSeed("perspective", "perspective", "/pəˈspektɪv/", "góc nhìn", "Consider the topic from another perspective."),
                DailyWordSeed("emphasize", "emphasize", "/ˈemfəsaɪz/", "nhấn mạnh", "Use clear verbs to emphasize key results."),
                DailyWordSeed("revise", "revise", "/rɪˈvaɪz/", "chỉnh sửa, ôn lại", "Write first, then revise after a short break.")
            )
        ),
        PackTemplate(
            theme = "Phỏng vấn & Phát triển bản thân",
            words = listOf(
                DailyWordSeed("initiative", "initiative", "/ɪˈnɪʃətɪv/", "tính chủ động", "Taking initiative shows strong ownership."),
                DailyWordSeed("collaborate", "collaborate", "/kəˈlæbəreɪt/", "phối hợp làm việc", "We collaborate across mobile and desktop teams."),
                DailyWordSeed("adaptable", "adaptable", "/əˈdæptəbl/", "linh hoạt thích nghi", "Stay adaptable when priorities shift."),
                DailyWordSeed("accomplish", "accomplish", "/əˈkʌmplɪʃ/", "hoàn thành xuất sắc", "You can accomplish more with smaller goals."),
                DailyWordSeed("feedback", "feedback", "/ˈfiːdbæk/", "phản hồi góp ý", "Honest feedback guides targeted improvement.")
            )
        ),
        PackTemplate(
            theme = "Tâm lý học tập & Động lực",
            words = listOf(
                DailyWordSeed("overwhelm", "overwhelm", "/ˌəʊvəˈwelm/", "choáng ngợp, quá tải", "Big vague tasks often trigger overwhelm."),
                DailyWordSeed("mindset", "mindset", "/ˈmaɪndset/", "tư duy", "A growth mindset turns mistakes into lessons."),
                DailyWordSeed("autonomous", "autonomous", "/ɔːˈtɒnəməs/", "tự chủ", "Daily checklists build autonomous study habits."),
                DailyWordSeed("gratifying", "gratifying", "/ˈɡrætɪfaɪɪŋ/", "mang lại sự hài lòng", "Seeing a seven-day streak is gratifying."),
                DailyWordSeed("persevere", "persevere", "/ˌpɜːsɪˈvɪə/", "kiên trì vượt khó", "Persevere for just five minutes to break inertia.")
            )
        ),
        PackTemplate(
            theme = "Cuộc sống hằng ngày & Sắp xếp thời gian",
            words = listOf(
                DailyWordSeed("schedule", "schedule", "/ˈʃedjuːl/", "lịch trình", "Reserve a ten-minute slot in your schedule."),
                DailyWordSeed("allocate", "allocate", "/ˈæləkeɪt/", "phân bổ", "Allocate five minutes to review due flashcards."),
                DailyWordSeed("postpone", "postpone", "/pəʊstˈpəʊn/", "hoãn lại", "Do not postpone easy wins until tonight."),
                DailyWordSeed("errand", "errand", "/ˈerənd/", "việc vặt cần làm", "Finish quick errands after your focus block."),
                DailyWordSeed("unwind", "unwind", "/ˌʌnˈwaɪnd/", "thư giãn sau giờ làm", "Unwind guilt-free once your tasks are logged.")
            )
        ),
        PackTemplate(
            theme = "Thảo luận & Tranh luận lịch sự",
            words = listOf(
                DailyWordSeed("acknowledge", "acknowledge", "/əkˈnɒlɪdʒ/", "ghi nhận, thừa nhận", "I acknowledge your point about time constraints."),
                DailyWordSeed("valid", "valid", "/ˈvælɪd/", "hợp lý, có cơ sở", "That is a valid concern worth testing."),
                DailyWordSeed("compromise", "compromise", "/ˈkɒmprəmaɪz/", "thỏa hiệp", "We found a practical compromise for both platforms."),
                DailyWordSeed("propose", "propose", "/prəˈpəʊz/", "đề xuất", "I propose starting with a five-minute trial."),
                DailyWordSeed("consensus", "consensus", "/kənˈsensəs/", "sự đồng thuận", "The team reached consensus before coding.")
            )
        ),
        PackTemplate(
            theme = "Ôn tập & Củng cố trí nhớ (SRS)",
            words = listOf(
                DailyWordSeed("interval", "interval", "/ˈɪntəvl/", "khoảng cách thời gian", "Spaced repetition doubles the review interval."),
                DailyWordSeed("recall", "recall", "/rɪˈkɔːl/", "nhớ lại chủ động", "Active recall strengthens long-term memory."),
                DailyWordSeed("reinforce", "reinforce", "/ˌriːɪnˈfɔːs/", "củng cố", "Speaking the example aloud reinforces usage."),
                DailyWordSeed("mastery", "mastery", "/ˈmɑːstəri/", "sự thành thạo", "Mastery grows from steady daily repetition."),
                DailyWordSeed("durable", "durable", "/ˈdjʊərəbl/", "bền vững, lâu dài", "Short focused reviews build durable knowledge.")
            )
        )
    )
}
