package com.livestream.broadcast;

import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;

// 시청 주소에 붙은 브라우저 번호(v)와 재생 번호(p)(PRD viewer V9)
record WatchNumbers(String viewer, String play) {

    private static final Pattern NUMBER = Pattern.compile("[A-Za-z0-9_-]{22}");

    // query에는 시청자가 넣은 아무 값이나 온다. v와 p가 각각 하나씩 있고 모양이 맞을 때만 쓴다
    static Optional<WatchNumbers> from(String query) {
        if (query == null) {
            return Optional.empty();
        }
        String[] parameters = query.split("&");
        return only(parameters, "v=")
                .flatMap(viewer -> only(parameters, "p=").map(play -> new WatchNumbers(viewer, play)));
    }

    private static Optional<String> only(String[] parameters, String prefix) {
        List<String> values = Arrays.stream(parameters).filter(parameter -> parameter.startsWith(prefix))
                .map(parameter -> parameter.substring(prefix.length())).toList();
        return values.size() == 1 && NUMBER.matcher(values.get(0)).matches()
                ? Optional.of(values.get(0)) : Optional.empty();
    }
}
