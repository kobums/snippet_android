package com.gowoobro.snippet.core.util

/**
 * 독서 시간·페이스 표시 문자열.
 *
 * 타이머 화면·타이머 알림·완료 화면·세션 카드가 같은 규칙으로 보이도록 한곳에 둔다.
 */
object DurationFormats {

    /** 초 → `HH:MM:SS` (타이머 화면, 타이머 알림) */
    fun clock(seconds: Long): String {
        val h = seconds / 3600
        val m = (seconds % 3600) / 60
        val s = seconds % 60
        return "%02d:%02d:%02d".format(h, m, s)
    }

    /** 초 → `1시간 5분` / `5분` (1분 미만은 버린다) */
    fun hoursMinutes(seconds: Long): String {
        val h = seconds / 3600
        val m = (seconds % 3600) / 60
        return if (h > 0) "${h}시간 ${m}분" else "${m}분"
    }

    /** 페이지당 분 → `1.5 min/p` */
    fun pace(minutesPerPage: Double): String = "%.1f min/p".format(minutesPerPage)
}
