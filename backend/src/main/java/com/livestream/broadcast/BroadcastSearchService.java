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
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Service
class BroadcastSearchService {
    private static final Logger log = LoggerFactory.getLogger(BroadcastSearchService.class);
    private static final int PAGE_SIZE = BroadcastListService.PAGE_SIZE;
    private static final String WHITESPACE = "[\\s\\p{Z}\\uFEFF]";
    private static final Pattern EDGE_WHITESPACE =
            Pattern.compile("\\A" + WHITESPACE + "+|(?<!" + WHITESPACE + ")" + WHITESPACE + "+\\z");
    private static final Pattern TAG = Pattern.compile(ChannelTagRules.NAME_PATTERN);
    private static final Pattern RANK_MEMBER = Pattern.compile("[0-9]{19}:[1-9][0-9]{0,18}");
    private static final Comparator<RankPosition> RANK_ORDER =
            Comparator.comparingLong(RankPosition::viewerCount).thenComparing(RankPosition::member).reversed();
    private static final Comparator<RankPosition> ASC_RANK_ORDER =
            Comparator.comparingLong(RankPosition::viewerCount).thenComparing(RankPosition::member, Comparator.reverseOrder());
    private static final Comparator<RankPosition> LATEST_RANK_ORDER =
            Comparator.comparing(RankPosition::startedAt).thenComparing(RankPosition::member).reversed();
    private static final Comparator<StartCursor> START_ORDER =
            Comparator.comparing(StartCursor::startedAt).thenComparingLong(StartCursor::broadcastId);
    private static final Comparator<StartCursor> LATEST_START_ORDER =
            Comparator.comparing(StartCursor::startedAt).reversed().thenComparingLong(StartCursor::broadcastId);

    private final ViewerSnapshot viewerSnapshot;
    private final BroadcastMapper broadcastMapper;

    BroadcastSearchService(ViewerSnapshot viewerSnapshot, BroadcastMapper broadcastMapper) {
        this.viewerSnapshot = viewerSnapshot;
        this.broadcastMapper = broadcastMapper;
    }

    BroadcastSearchPage exploreBroadcasts(BroadcastExploreRequest request) {
        String sort = Objects.requireNonNullElse(request.sort(), "VIEWERS_DESC");
        if (!List.of("VIEWERS_DESC", "VIEWERS_ASC", "LATEST").contains(sort)) {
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
        if (sort.equals("VIEWERS_DESC") && categoryId == null && tags.isEmpty()) {
            throw new BusinessException(ErrorCode.INVALID_INPUT);
        }
        var filter = new BroadcastExploreFilter(categoryId, List.copyOf(tags), sort);
        // 태그에는 구분자(쉼표와 콜론)가 들어갈 수 없다.
        String prefix = sort + ":" + categoryId + ":" + String.join(",", tags) + ":";
        String token = request.cursor();
        if (token != null && !token.startsWith(prefix)) {
            throw new BusinessException(ErrorCode.INVALID_INPUT);
        }
        Cursor position = parseCursor(token == null ? null : token.substring(prefix.length()), sort.equals("LATEST"));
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
        return search(parseCursor(cursor, false), query, null);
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
            String sort = filter == null ? "VIEWERS_DESC" : filter.sort();
            if (snapshot == null) {
                return byStart(candidates, position instanceof StartCursor start ? start : null, details,
                        sort.equals("LATEST") ? LATEST_START_ORDER : START_ORDER);
            }
            RankPosition after = position instanceof RankedCursor rank && rank.snapshot() == snapshot
                    ? rank.position() : null;
            Comparator<RankPosition> order = switch (sort) {
                case "VIEWERS_ASC" -> ASC_RANK_ORDER;
                case "LATEST" -> LATEST_RANK_ORDER;
                default -> RANK_ORDER;
            };
            return byRank(snapshot, candidates, after, details, order, sort.equals("LATEST"));
        } catch (RedisConnectionFailureException | QueryTimeoutException | ResponseStatusException e) {
            // ResponseStatusException은 읽는 도중 판이 만료됐을 때 ViewerSnapshot이 던진다. 그대로 내보내면 비로그인 사용자는 401을 받는다
            log.error("Broadcast search viewer counts unavailable", e);
            throw new BusinessException(ErrorCode.VIEWER_COUNT_UNAVAILABLE);
        }
    }

    private Long chooseSnapshot(Cursor cursor) {
        if (cursor instanceof RankedCursor ranked && viewerSnapshot.isSearchSnapshotAlive(ranked.snapshot())) {
            return ranked.snapshot();
        }
        return viewerSnapshot.currentSnapshot().filter(viewerSnapshot::isSearchSnapshotAlive).orElse(null);
    }

    private BroadcastSearchPage byRank(long snapshot, List<BroadcastSearchCandidate> candidates, RankPosition after,
                                       Function<List<Long>, List<BroadcastListRow>> details,
                                       Comparator<RankPosition> order, boolean latest) {
        Map<Long, Long> counts = viewerSnapshot.readSearchCounts(snapshot,
                candidates.stream().map(BroadcastSearchCandidate::broadcastId).toList());
        List<RankedCandidate> window = candidates.stream()
                .filter(candidate -> counts.containsKey(candidate.broadcastId()))
                .map(candidate -> new RankedCandidate(candidate.broadcastId(),
                        new RankPosition(counts.get(candidate.broadcastId()),
                                ViewerSnapshot.rankMember(candidate.broadcastId(), candidate.startedAt()), candidate.startedAt())))
                .filter(candidate -> after == null || order.compare(candidate.position(), after) > 0)
                .sorted(Comparator.comparing(RankedCandidate::position, order))
                .limit(PAGE_SIZE + 1)
                .toList();
        String nextCursor = null;
        if (window.size() > PAGE_SIZE) {
            RankPosition last = window.get(PAGE_SIZE - 1).position();
            nextCursor = latest
                    ? "latest:" + snapshot + ":" + last.member() + ":" + last.startedAt()
                    : "rank:" + snapshot + ":" + last.viewerCount() + ":" + last.member();
        }
        List<Long> ids = window.stream().limit(PAGE_SIZE).map(RankedCandidate::broadcastId).toList();
        return page(snapshot, ids, counts, nextCursor, details);
    }

    private BroadcastSearchPage byStart(List<BroadcastSearchCandidate> candidates, StartCursor after,
                                       Function<List<Long>, List<BroadcastListRow>> details,
                                       Comparator<StartCursor> order) {
        List<StartCursor> window = candidates.stream()
                .map(candidate -> new StartCursor(candidate.startedAt(), candidate.broadcastId()))
                .filter(candidate -> after == null || order.compare(candidate, after) > 0)
                .sorted(order)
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

    private static Cursor parseCursor(String token, boolean latest) {
        if (token == null) {
            return null;
        }
        try {
            if (!latest && token.length() <= 100 && token.startsWith("rank:")) {
                String[] parts = token.split(":", 4);
                if (parts.length == 4 && RANK_MEMBER.matcher(parts[3]).matches()) {
                    long snapshot = Long.parseLong(parts[1]);
                    long count = Long.parseLong(parts[2]);
                    Long.parseLong(parts[3].substring(20));
                    if (snapshot > 0 && count >= 0) {
                        return new RankedCursor(snapshot, new RankPosition(count, parts[3], null));
                    }
                }
            }
            if (latest && token.length() <= 100 && token.startsWith("latest:")) {
                String[] parts = token.split(":", 5);
                if (parts.length == 5 && RANK_MEMBER.matcher(parts[2] + ":" + parts[3]).matches()) {
                    long snapshot = Long.parseLong(parts[1]);
                    long broadcastId = Long.parseLong(parts[3]);
                    LocalDateTime startedAt = LocalDateTime.parse(parts[4]);
                    String member = parts[2] + ":" + parts[3];
                    if (snapshot > 0 && member.equals(ViewerSnapshot.rankMember(broadcastId, startedAt))) {
                        return new RankedCursor(snapshot, new RankPosition(0, member, startedAt));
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
        } catch (NumberFormatException | DateTimeParseException | ArithmeticException e) {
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

    private record RankPosition(long viewerCount, String member, LocalDateTime startedAt) {
    }

    private record RankedCandidate(long broadcastId, RankPosition position) {
    }
}
