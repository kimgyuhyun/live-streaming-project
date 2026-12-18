package com.livestream.broadcast;

import com.livestream.category.Category;
import com.livestream.channel.ChannelTagRules;
import com.livestream.common.error.BusinessException;
import com.livestream.common.error.ErrorCode;
import java.time.LocalDateTime;
import java.time.format.DateTimeParseException;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeSet;
import java.util.Objects;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Service
class BroadcastSearchService {
    private static final int PAGE_SIZE = BroadcastListService.PAGE_SIZE;
    private static final String WHITESPACE = "[\\s\\p{Z}\\uFEFF]";
    private static final Pattern EDGE_WHITESPACE =
            Pattern.compile("\\A" + WHITESPACE + "+|(?<!" + WHITESPACE + ")" + WHITESPACE + "+\\z");
    private static final Pattern TAG = Pattern.compile(ChannelTagRules.NAME_PATTERN);
    private static final Pattern RANK_MEMBER = Pattern.compile("[0-9]{19}:[1-9][0-9]{0,18}");
    private static final Comparator<RankPosition> RANK_ORDER =
            Comparator.comparingLong(RankPosition::viewerCount).thenComparing(RankPosition::member).reversed();
    private static final Comparator<StartCursor> START_ORDER =
            Comparator.comparing(StartCursor::startedAt).thenComparingLong(StartCursor::broadcastId);

    private final ViewerSnapshot viewerSnapshot;
    private final BroadcastMapper broadcastMapper;

    BroadcastSearchService(ViewerSnapshot viewerSnapshot, BroadcastMapper broadcastMapper) {
        this.viewerSnapshot = viewerSnapshot;
        this.broadcastMapper = broadcastMapper;
    }

    BroadcastSearchPage exploreBroadcasts(BroadcastExploreRequest request) {
        String sort = Objects.requireNonNullElse(request.sort(), "VIEWERS_DESC");
        if (!sort.equals("VIEWERS_DESC")) {
            throw new BusinessException(ErrorCode.INVALID_INPUT);
        }
        Long categoryId = parseCategory(request.categoryId());
        var tags = new TreeSet<String>();
        for (String raw : request.tags()) {
            String tag = EDGE_WHITESPACE.matcher(raw).replaceAll("");
            if (!TAG.matcher(tag).matches()) {
                throw new BusinessException(ErrorCode.INVALID_INPUT);
            }
            tags.add(tag.toLowerCase(Locale.ROOT));
            if (tags.size() > 5) {
                throw new BusinessException(ErrorCode.INVALID_INPUT);
            }
        }
        if (categoryId == null && tags.isEmpty()) {
            throw new BusinessException(ErrorCode.INVALID_INPUT);
        }
        var filter = new BroadcastExploreFilter(categoryId, List.copyOf(tags), sort);
        // 태그에는 구분자(쉼표와 콜론)가 들어갈 수 없다.
        String prefix = sort + ":" + categoryId + ":" + String.join(",", tags) + ":";
        String token = request.cursor();
        if (token != null && !token.startsWith(prefix)) {
            throw new BusinessException(ErrorCode.INVALID_INPUT);
        }
        Cursor position = parseCursor(token == null ? null : token.substring(prefix.length()));
        var result = search(position, null, filter);
        return new BroadcastSearchPage(result.snapshot(), result.items(), result.hasMore(),
                result.hasMore() ? prefix + result.nextCursor() : null);
    }

    private static Long parseCategory(String value) {
        if (value == null) {
            return null;
        }
        try {
            long id = Long.parseLong(value);
            if (id > 0 && value.matches("[0-9]+")) {
                return id;
            }
        } catch (NumberFormatException e) {
            throw new BusinessException(ErrorCode.INVALID_INPUT);
        }
        throw new BusinessException(ErrorCode.INVALID_INPUT);
    }

    BroadcastSearchPage searchBroadcasts(String q, String cursor) {
        String query = q == null ? "" : EDGE_WHITESPACE.matcher(q).replaceAll("");
        if (query.isEmpty() || query.length() > 30) {
            throw new BusinessException(ErrorCode.INVALID_INPUT);
        }
        return search(parseCursor(cursor), query, null);
    }

    private BroadcastSearchPage search(Cursor position, String query, BroadcastExploreFilter filter) {
        try {
            Long snapshot = chooseSnapshot(position);
            List<BroadcastSearchCandidate> candidates = filter == null
                    ? broadcastMapper.findLiveSearchCandidates(query)
                    : broadcastMapper.findLiveExploreCandidates(filter);
            Function<List<Long>, List<BroadcastListRow>> details = filter == null
                    ? ids -> broadcastMapper.findLiveSearchRows(ids, query)
                    : ids -> broadcastMapper.findLiveExploreRows(ids, filter);
            if (candidates.isEmpty()) {
                return new BroadcastSearchPage(snapshot, List.of(), false, null);
            }
            if (snapshot == null) {
                return byStart(candidates, position instanceof StartCursor start ? start : null, details);
            }
            RankPosition after = position instanceof RankedCursor rank && rank.snapshot() == snapshot
                    ? rank.position() : null;
            return byRank(snapshot, candidates, after, details);
        } catch (RedisConnectionFailureException | QueryTimeoutException e) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, null, e);
        }
    }

    private Long chooseSnapshot(Cursor cursor) {
        if (cursor instanceof RankedCursor ranked && viewerSnapshot.isSearchSnapshotAlive(ranked.snapshot())) {
            return ranked.snapshot();
        }
        return viewerSnapshot.currentSnapshot().filter(viewerSnapshot::isSearchSnapshotAlive).orElse(null);
    }

    private BroadcastSearchPage byRank(long snapshot, List<BroadcastSearchCandidate> candidates, RankPosition after,
                                       Function<List<Long>, List<BroadcastListRow>> details) {
        Map<Long, Long> counts = viewerSnapshot.readSearchCounts(snapshot,
                candidates.stream().map(BroadcastSearchCandidate::broadcastId).toList());
        List<RankedCandidate> window = candidates.stream()
                .filter(candidate -> counts.containsKey(candidate.broadcastId()))
                .map(candidate -> new RankedCandidate(candidate.broadcastId(),
                        new RankPosition(counts.get(candidate.broadcastId()),
                                ViewerSnapshot.rankMember(candidate.broadcastId(), candidate.startedAt()))))
                .filter(candidate -> after == null || RANK_ORDER.compare(candidate.position(), after) > 0)
                .sorted(Comparator.comparing(RankedCandidate::position, RANK_ORDER))
                .limit(PAGE_SIZE + 1)
                .toList();
        String nextCursor = null;
        if (window.size() > PAGE_SIZE) {
            RankPosition last = window.get(PAGE_SIZE - 1).position();
            nextCursor = "rank:" + snapshot + ":" + last.viewerCount() + ":" + last.member();
        }
        List<Long> ids = window.stream().limit(PAGE_SIZE).map(RankedCandidate::broadcastId).toList();
        return page(snapshot, ids, counts, nextCursor, details);
    }

    private BroadcastSearchPage byStart(List<BroadcastSearchCandidate> candidates, StartCursor after,
                                       Function<List<Long>, List<BroadcastListRow>> details) {
        List<StartCursor> window = candidates.stream()
                .map(candidate -> new StartCursor(candidate.startedAt(), candidate.broadcastId()))
                .filter(candidate -> after == null || START_ORDER.compare(candidate, after) > 0)
                .sorted(START_ORDER)
                .limit(PAGE_SIZE + 1)
                .toList();
        String nextCursor = null;
        if (window.size() > PAGE_SIZE) {
            StartCursor last = window.get(PAGE_SIZE - 1);
            nextCursor = "start:" + last.startedAt() + ":" + last.broadcastId();
        }
        List<Long> ids = window.stream().limit(PAGE_SIZE).map(StartCursor::broadcastId).toList();
        return page(null, ids, Map.of(), nextCursor, details);
    }

    private BroadcastSearchPage page(Long snapshot, List<Long> ids, Map<Long, Long> counts, String nextCursor,
                                       Function<List<Long>, List<BroadcastListRow>> details) {
        if (ids.isEmpty()) {
            return new BroadcastSearchPage(snapshot, List.of(), false, null);
        }
        Map<Long, BroadcastListRow> rows = details.apply(ids).stream()
                .collect(Collectors.toMap(BroadcastListRow::broadcastId, Function.identity()));
        List<BroadcastListItem> items = ids.stream()
                .filter(rows::containsKey)
                .map(id -> item(rows.get(id), counts.get(id)))
                .toList();
        return new BroadcastSearchPage(snapshot, items, nextCursor != null, nextCursor);
    }

    private static BroadcastListItem item(BroadcastListRow row, Long viewerCount) {
        Category category = row.categoryId() == null ? null : new Category(row.categoryId(), row.categoryName());
        List<String> tags = row.tagsCsv() == null ? List.of() : List.of(row.tagsCsv().split(","));
        return new BroadcastListItem(row.broadcastId(), row.channelId(), row.channelName(),
                Objects.requireNonNullElse(row.title(), row.channelName() + "의 방송"), viewerCount, row.startedAt(),
                category, tags);
    }

    private static Cursor parseCursor(String token) {
        if (token == null) {
            return null;
        }
        try {
            if (token.length() <= 100 && token.startsWith("rank:")) {
                String[] parts = token.split(":", 4);
                if (parts.length == 4 && RANK_MEMBER.matcher(parts[3]).matches()) {
                    long snapshot = Long.parseLong(parts[1]);
                    long count = Long.parseLong(parts[2]);
                    Long.parseLong(parts[3].substring(20));
                    if (snapshot > 0 && count >= 0) {
                        return new RankedCursor(snapshot, new RankPosition(count, parts[3]));
                    }
                }
            }
            if (token.length() <= 100 && token.startsWith("start:")) {
                int separator = token.lastIndexOf(':');
                if (separator > "start:".length()) {
                    long broadcastId = Long.parseLong(token.substring(separator + 1));
                    if (broadcastId > 0) {
                        LocalDateTime startedAt = LocalDateTime.parse(token.substring("start:".length(), separator));
                        return new StartCursor(startedAt, broadcastId);
                    }
                }
            }
        } catch (NumberFormatException | DateTimeParseException e) {
            throw new BusinessException(ErrorCode.INVALID_INPUT);
        }
        throw new BusinessException(ErrorCode.INVALID_INPUT);
    }

    private sealed interface Cursor permits RankedCursor, StartCursor {
    }

    private record RankedCursor(long snapshot, RankPosition position) implements Cursor {
    }

    private record StartCursor(LocalDateTime startedAt, long broadcastId) implements Cursor {
    }

    private record RankPosition(long viewerCount, String member) {
    }

    private record RankedCandidate(long broadcastId, RankPosition position) {
    }
}
