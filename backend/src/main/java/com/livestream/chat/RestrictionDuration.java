package com.livestream.chat;

// 활동 제한 기간. minutes가 null이면 영구다
public enum RestrictionDuration {
    TEN_MINUTES(10),
    ONE_DAY(24 * 60),
    SEVEN_DAYS(7 * 24 * 60),
    PERMANENT(null);

    private final Integer minutes;

    RestrictionDuration(Integer minutes) {
        this.minutes = minutes;
    }

    public Integer getMinutes() {
        return minutes;
    }
}
