package com.smsrelay.app.domain

object OtpExtractor {

    private val CHINESE_KEYWORDS = listOf(
        "动态验证码",
        "短信验证码",
        "安全验证码",
        "验证码",
        "校验码",
        "动态码",
        "确认码",
        "安全码",
        "认证码",
        "登录码",
        "登陆码",
        "随机码",
        "提取码",
        "口令"
    )

    private val ENGLISH_KEYWORDS = listOf(
        "one-time password",
        "one time password",
        "verification code",
        "security code",
        "verify code",
        "auth code",
        "passcode",
        "verification",
        "verify",
        "otp",
        "pin",
        "code"
    )

    private val KEYWORD_REGEX: Regex by lazy {
        val all = (CHINESE_KEYWORDS + ENGLISH_KEYWORDS)
            .sortedByDescending { it.length }
            .joinToString("|") { kw ->
                val escaped = Regex.escape(kw)
                if (kw.first().isLetter() && kw.first().code < 128) {
                    "\\b$escaped\\b"
                } else {
                    escaped
                }
            }
        Regex(all, RegexOption.IGNORE_CASE)
    }

    private val AFTER_PURE_DIGIT_REGEX = Regex(
        """^[\s:：为是=,，\-—(（\[【'`"“”#]{0,18}?([0-9]{4,8})(?![0-9])"""
    )

    private val AFTER_PREFIXED_DIGIT_REGEX = Regex(
        """^[\s:：为是=,，(（\[【'`"“”]{0,12}?[A-Za-z]-([0-9]{4,8})(?![0-9])"""
    )

    private val AFTER_ALPHANUM_REGEX = Regex(
        """^[\s:：为是=,，(（\[【'`"“”]{0,8}?((?=[A-Za-z0-9]{4,8}(?![A-Za-z0-9]))(?=[A-Za-z0-9]*[0-9])[A-Za-z0-9]{4,8})(?![A-Za-z0-9])"""
    )

    private val BEFORE_DIGIT_REGEX = Regex(
        """(?<![0-9])([0-9]{4,8})(?![0-9])[\s】\]）),，。\-—]{0,4}(?:is\s+your|为您的|是您的|是你的|为你的|为|是)?\s*$""",
        RegexOption.IGNORE_CASE
    )

    private val DATE_SPAN_REGEX = Regex(
        """\b(?:19|20)\d{2}[-/.]\d{1,2}[-/.]\d{1,2}\b|\b(?:19|20)\d{2}年\d{1,2}月(?:\d{1,2}日)?|\b(?:19|20)(?:0[1-9]|1[0-2])(?:0[1-9]|[12]\d|3[01])\b"""
    )

    private val TIME_SPAN_REGEX = Regex(
        """(?<!\d)\d{1,2}:\d{2}(?::\d{2})?(?!\d)"""
    )

    private val PHONE_SPAN_REGEX = Regex(
        """(?<!\d)1[3-9]\d{9}(?!\d)|(?<!\d)\d{2,4}-\d{3,4}-\d{3,4}(?!\d)|(?<!\d)\d{3,4}-\d{7,8}(?!\d)|\+\d{1,3}[\s-]?\d{6,12}"""
    )

    private val CURRENCY_SPAN_REGEX = Regex(
        """(?:[¥￥$€£]|RMB|USD|CNY|EUR|HKD|GBP)\s*\d+(?:[.,]\d+)?|\d+(?:[.,]\d+)?\s*(?:元|块|圆|角|分|美元|欧元|港币|英镑|RMB|USD|CNY|EUR|HKD|GBP)""",
        RegexOption.IGNORE_CASE
    )

    private val DECIMAL_NUMBER_REGEX = Regex("""(?<!\d)\d+\.\d+(?!\d)""")

    private val PHONE_PREFIX_CONTEXT_REGEX = Regex(
        """(?:电话|致电|热线|客服|联系|拨打|tel|call|phone|hotline)\s*[:：]?\s*$""",
        RegexOption.IGNORE_CASE
    )

    fun extract(content: String): String? {
        if (content.isBlank()) return null

        val forbiddenRanges = collectForbiddenRanges(content)

        val keywordMatches = KEYWORD_REGEX.findAll(content).toList()
        if (keywordMatches.isEmpty()) return null

        // First pass: pure numeric digits directly after a keyword (highest precision).
        for (kwMatch in keywordMatches) {
            val start = kwMatch.range.last + 1
            if (start < content.length) {
                val windowEnd = (start + 32).coerceAtMost(content.length)
                val slice = content.substring(start, windowEnd)

                AFTER_PREFIXED_DIGIT_REGEX.find(slice)?.let { m ->
                    val group = m.groups[1]!!
                    val absStart = start + group.range.first
                    val absEnd = start + group.range.last
                    if (isValidCandidate(content, group.value, absStart, absEnd, forbiddenRanges, numeric = true)) {
                        return group.value
                    }
                }

                AFTER_PURE_DIGIT_REGEX.find(slice)?.let { m ->
                    val group = m.groups[1]!!
                    val absStart = start + group.range.first
                    val absEnd = start + group.range.last
                    if (isValidCandidate(content, group.value, absStart, absEnd, forbiddenRanges, numeric = true)) {
                        return group.value
                    }
                }

                // Scan slightly further in case there is a harmless word between keyword and code (e.g. "code for login is 482913").
                findBestNumericInWindow(content, start, windowEnd, forbiddenRanges)?.let { return it }
            }
        }

        // Second pass: digits right before a keyword (e.g. "482913 is your verification code", "【123456】是您的验证码").
        for (kwMatch in keywordMatches) {
            val end = kwMatch.range.first
            if (end > 0) {
                val windowStart = (end - 28).coerceAtLeast(0)
                val slice = content.substring(windowStart, end)
                BEFORE_DIGIT_REGEX.find(slice)?.let { m ->
                    val group = m.groups[1]!!
                    val absStart = windowStart + group.range.first
                    val absEnd = windowStart + group.range.last
                    if (isValidCandidate(content, group.value, absStart, absEnd, forbiddenRanges, numeric = true)) {
                        return group.value
                    }
                }
                // Check prefixed code before keyword like "G-582913 is your Google verification code".
                val prefixedBefore = Regex(
                    """[A-Za-z]-([0-9]{4,8})(?![0-9])"""
                ).findAll(slice).lastOrNull()
                if (prefixedBefore != null) {
                    val group = prefixedBefore.groups[1]!!
                    val absStart = windowStart + group.range.first
                    val absEnd = windowStart + group.range.last
                    if (isValidCandidate(content, group.value, absStart, absEnd, forbiddenRanges, numeric = true)) {
                        return group.value
                    }
                }
                findBestNumericInWindow(content, windowStart, end, forbiddenRanges)?.let { return it }
            }
        }

        // Third pass: alphanumeric code directly after keyword (must contain at least 1 digit).
        for (kwMatch in keywordMatches) {
            val start = kwMatch.range.last + 1
            if (start < content.length) {
                val windowEnd = (start + 20).coerceAtMost(content.length)
                val slice = content.substring(start, windowEnd)
                AFTER_ALPHANUM_REGEX.find(slice)?.let { m ->
                    val group = m.groups[1]!!
                    val absStart = start + group.range.first
                    val absEnd = start + group.range.last
                    val candidate = group.value
                    if (isValidCandidate(content, candidate, absStart, absEnd, forbiddenRanges, numeric = candidate.all { it.isDigit() })) {
                        return candidate
                    }
                }
            }
        }

        return null
    }

    private fun findBestNumericInWindow(
        fullText: String,
        windowStart: Int,
        windowEnd: Int,
        forbiddenRanges: List<IntRange>
    ): String? {
        val slice = fullText.substring(windowStart, windowEnd)
        val regex = Regex("""(?<![0-9A-Za-z])([0-9]{4,8})(?![0-9A-Za-z])""")
        for (match in regex.findAll(slice)) {
            val group = match.groups[1]!!
            val absStart = windowStart + group.range.first
            val absEnd = windowStart + group.range.last
            if (isValidCandidate(fullText, group.value, absStart, absEnd, forbiddenRanges, numeric = true)) {
                return group.value
            }
        }
        return null
    }

    private fun collectForbiddenRanges(text: String): List<IntRange> {
        val ranges = mutableListOf<IntRange>()
        DATE_SPAN_REGEX.findAll(text).forEach { ranges.add(it.range) }
        TIME_SPAN_REGEX.findAll(text).forEach { ranges.add(it.range) }
        PHONE_SPAN_REGEX.findAll(text).forEach { ranges.add(it.range) }
        CURRENCY_SPAN_REGEX.findAll(text).forEach { ranges.add(it.range) }
        DECIMAL_NUMBER_REGEX.findAll(text).forEach { ranges.add(it.range) }
        return ranges
    }

    private fun isValidCandidate(
        fullText: String,
        candidate: String,
        start: Int,
        end: Int,
        forbiddenRanges: List<IntRange>,
        numeric: Boolean
    ): Boolean {
        val candidateRange = start..end
        if (forbiddenRanges.any { it.first <= candidateRange.last && candidateRange.first <= it.last }) {
            return false
        }

        if (numeric) {
            if (candidate.length == 4) {
                val asInt = candidate.toIntOrNull()
                if (asInt != null && asInt in 1990..2099) return false
            }
            // Reject if immediately followed by year/month/day unit.
            if (end + 1 < fullText.length) {
                val nextChar = fullText[end + 1]
                if (nextChar == '年' || nextChar == '月' || nextChar == '日' || nextChar == '%') {
                    return false
                }
            }
            // Reject if preceded by a phone-call label.
            val lookbackStart = (start - 16).coerceAtLeast(0)
            val prefix = fullText.substring(lookbackStart, start)
            if (PHONE_PREFIX_CONTEXT_REGEX.containsMatchIn(prefix)) {
                return false
            }
            // Reject if directly adjacent to a digit-hyphen-digit phone segment like 400-800-1234.
            if (start >= 2 && fullText[start - 1] == '-' && fullText[start - 2].isDigit()) {
                return false
            }
            if (end + 2 < fullText.length && fullText[end + 1] == '-' && fullText[end + 2].isDigit()) {
                return false
            }
        } else {
            // Alphanumeric codes must contain at least one digit and not be an obvious version string.
            if (candidate.none { it.isDigit() }) return false
            if (candidate.length < 4 || candidate.length > 8) return false
        }

        return true
    }
}
