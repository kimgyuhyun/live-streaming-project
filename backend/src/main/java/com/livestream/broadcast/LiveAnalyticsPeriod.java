package com.livestream.broadcast;

import com.livestream.common.error.BusinessException;
import com.livestream.common.error.ErrorCode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.regex.Pattern;

record LiveAnalyticsPeriod(LocalDateTime startAt, LocalDateTime endAt) {

    private static final ZoneId KOREA = ZoneId.of("Asia/Seoul");
    private static final Pattern DATE = Pattern.compile("[0-9]{4}-[0-9]{2}-[0-9]{2}");
    private static final int MAX_DAYS = 90;

    static LiveAnalyticsPeriod of(String from, String to) {
        LocalDate start = parse(from);
        LocalDate end = parse(to);
        if (end.isBefore(start) || ChronoUnit.DAYS.between(start, end) >= MAX_DAYS) {
            throw new BusinessException(ErrorCode.INVALID_INPUT);
        }
        return new LiveAnalyticsPeriod(utcStart(start), utcStart(end.plusDays(1)));
    }

    private static LocalDate parse(String value) {
        if (value == null || !DATE.matcher(value).matches() || value.startsWith("0000")) {
            throw new BusinessException(ErrorCode.INVALID_INPUT);
        }
        try {
            return LocalDate.parse(value);
        } catch (DateTimeParseException e) {
            throw new BusinessException(ErrorCode.INVALID_INPUT);
        }
    }

    private static LocalDateTime utcStart(LocalDate day) {
        return day.atStartOfDay(KOREA).withZoneSameInstant(ZoneOffset.UTC).toLocalDateTime();
    }
}
