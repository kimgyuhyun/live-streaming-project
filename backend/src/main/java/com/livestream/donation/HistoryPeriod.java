package com.livestream.donation;

import com.livestream.common.error.BusinessException;
import com.livestream.common.error.ErrorCode;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.regex.Pattern;

record HistoryPeriod(LocalDateTime startAt, LocalDateTime endAt, Long beforeId) {

    private static final ZoneId KOREA = ZoneId.of("Asia/Seoul");

    static HistoryPeriod of(int year, int month, Long beforeId) {
        if (year < 1 || year > 9998 || month < 1 || month > 12 || (beforeId != null && beforeId <= 0)) {
            throw new BusinessException(ErrorCode.INVALID_INPUT);
        }
        YearMonth selected = YearMonth.of(year, month);
        return new HistoryPeriod(utcStart(selected), utcStart(selected.plusMonths(1)), beforeId);
    }

    static HistoryPeriod ofYear(int year) {
        return new HistoryPeriod(of(year, 1, null).startAt(), of(year, 12, null).endAt(), null);
    }

    // Oracle 컨테이너의 UTC 시각을 저장한 created_at(TIMESTAMP)에 바로 비교한다.
    private static LocalDateTime utcStart(YearMonth month) {
        return month.atDay(1).atStartOfDay(KOREA).withZoneSameInstant(ZoneOffset.UTC).toLocalDateTime();
    }

    record ChargeCursor(String source, long id) {

        private static final Pattern FORMAT = Pattern.compile("([LP])-([1-9][0-9]*)");

        static ChargeCursor parse(String cursor) {
            if (cursor == null) {
                return null;
            }
            var match = FORMAT.matcher(cursor);
            if (!match.matches()) {
                throw new BusinessException(ErrorCode.INVALID_INPUT);
            }
            try {
                return new ChargeCursor(match.group(1), Long.parseLong(match.group(2)));
            } catch (NumberFormatException e) {
                throw new BusinessException(ErrorCode.INVALID_INPUT);
            }
        }
    }
}
