package com.livestream.broadcast;

import static org.mockito.Mockito.when;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.eq;
import static org.mockito.Mockito.anyList;
import static org.mockito.Mockito.argThat;
import static org.hamcrest.Matchers.hasItems;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.not;
import java.util.stream.IntStream;
import java.util.stream.Collectors;
import java.util.Optional;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import com.jayway.jsonpath.JsonPath;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.livestream.TestcontainersConfiguration;
import com.livestream.channel.ChannelMapper;
import com.livestream.channel.ChannelService;
import com.livestream.channel.UpdateTitleRequest;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
@Transactional
class BroadcastSearchIntegrationTest {
    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private BroadcastMapper mapper;

    @Autowired
    private MockMvc mvc;

    @Autowired
    private StringRedisTemplate redis;

    @Autowired
    private ChannelService channels;

    @Autowired
    private ChannelMapper channelMapper;

    @Autowired
    private TransactionTemplate transactions;

    private BroadcastSearchService search;

    @BeforeEach
    void setupSearch() {
        search = new BroadcastSearchService(mock(ViewerSnapshot.class), mapper);
    }

    @Nested
    class ProfileImage {

        @Test
        @DisplayName("should read the profile image in the main, fallback, explore and search rows when a live channel has one")
        void readsProfileImage() {
            String name = "그림" + UUID.randomUUID().toString().substring(0, 8);
            long id = broadcast(name, "제목", false);
            jdbc.update("UPDATE channel SET profile_image = 'profileprofileprofile1' WHERE name = ?", name);

            assertThat(mapper.findLiveRows(List.of(id))).extracting(BroadcastListRow::profileImage)
                    .containsExactly("profileprofileprofile1");
            assertThat(mapper.findLiveRowsByStart(0, 10_000)).filteredOn(row -> row.broadcastId() == id)
                    .extracting(BroadcastListRow::profileImage).containsExactly("profileprofileprofile1");
            assertThat(mapper.findLiveExploreRows(List.of(id), new BroadcastExploreFilter(null, List.of(), "LATEST")))
                    .extracting(BroadcastListRow::profileImage).containsExactly("profileprofileprofile1");
            assertThat(mapper.findLiveSearchRows(List.of(id), name)).extracting(BroadcastListRow::profileImage)
                    .containsExactly("profileprofileprofile1");
        }

        @Test
        @DisplayName("should carry the profile image of the row")
        void itemCarriesProfileImage() {
            BroadcastListRow row = new BroadcastListRow(1, 2, "채널", "제목", LocalDateTime.of(2026, 12, 25, 0, 0), null,
                    null, null, "profileprofileprofile1", null);

            assertThat(BroadcastListItem.of(row, 3L).profileImage()).isEqualTo("profileprofileprofile1");
        }
    }

    @Nested
    class PreviewImage {

        private static final String PROFILE = "profileprofileprofile1";
        private static final String PREVIEW = "previewpreviewpreview1";

        private long channelOf(long broadcastId) {
            return jdbc.queryForObject("SELECT channel_id FROM broadcast WHERE id = ?", Long.class, broadcastId);
        }

        private String uniqueName() {
            return "그림" + UUID.randomUUID().toString().substring(0, 8);
        }

        // 레코드는 SELECT 열 순서로 채워진다. 두 이미지에 다른 이름을 넣어 자리가 바뀌면 드러나게 한다
        @Test
        @DisplayName("should read the preview image next to the profile image without swapping them in the main, fallback, explore and search rows")
        void readsPreviewImage() {
            String name = uniqueName();
            long id = broadcast(name, "제목", false);
            channelMapper.updateProfileImage(channelOf(id), PROFILE);
            channelMapper.updatePreviewImage(channelOf(id), PREVIEW);

            assertThat(mapper.findLiveRows(List.of(id)))
                    .extracting(BroadcastListRow::profileImage, BroadcastListRow::previewImage)
                    .containsExactly(tuple(PROFILE, PREVIEW));
            assertThat(mapper.findLiveRowsByStart(0, 10_000)).filteredOn(row -> row.broadcastId() == id)
                    .extracting(BroadcastListRow::profileImage, BroadcastListRow::previewImage)
                    .containsExactly(tuple(PROFILE, PREVIEW));
            assertThat(mapper.findLiveExploreRows(List.of(id), new BroadcastExploreFilter(null, List.of(), "LATEST")))
                    .extracting(BroadcastListRow::profileImage, BroadcastListRow::previewImage)
                    .containsExactly(tuple(PROFILE, PREVIEW));
            assertThat(mapper.findLiveSearchRows(List.of(id), name))
                    .extracting(BroadcastListRow::profileImage, BroadcastListRow::previewImage)
                    .containsExactly(tuple(PROFILE, PREVIEW));
        }

        @Test
        @DisplayName("should show the same preview image on the next broadcast and none after it is deleted")
        void survivesRestart() {
            long first = broadcast(uniqueName(), "제목", false);
            long channelId = channelOf(first);
            channelMapper.updatePreviewImage(channelId, PREVIEW);
            assertThat(mapper.endLive(first, new BroadcastMapper.EndMetrics(null, null, null, null, null, null, null))).isEqualTo(1);
            mapper.insertLive(channelId);
            long second = mapper.findLiveIdByChannelId(channelId).orElseThrow();
            assertThat(second).isNotEqualTo(first);

            assertThat(mapper.findLiveRows(List.of(second))).extracting(BroadcastListRow::previewImage)
                    .containsExactly(PREVIEW);

            channelMapper.updatePreviewImage(channelId, null);

            assertThat(mapper.findLiveRows(List.of(second))).extracting(BroadcastListRow::previewImage)
                    .containsExactly((String) null);
        }

        // 썸네일 회차(ThumbnailRound)는 이 목록에서 5분이 지난 것을 고른다
        @Test
        @DisplayName("should still list the broadcast for the thumbnail round when the channel has a preview image")
        void keepsThumbnailTarget() {
            long id = broadcast(uniqueName(), "제목", false);
            channelMapper.updatePreviewImage(channelOf(id), PREVIEW);

            assertThat(mapper.findLiveBroadcasts()).extracting(LiveBroadcast::id).contains(id);
        }

        @Test
        @DisplayName("should carry the preview image of the row next to the profile image")
        void itemCarriesPreviewImage() {
            BroadcastListRow row = new BroadcastListRow(1, 2, "채널", "제목", LocalDateTime.of(2026, 12, 25, 0, 0), null,
                    null, null, PROFILE, PREVIEW);

            BroadcastListItem item = BroadcastListItem.of(row, 3L);

            assertThat(item.previewImage()).isEqualTo(PREVIEW);
            assertThat(item.profileImage()).isEqualTo(PROFILE);
        }
    }

    @Nested
    class Search {
        private void accepts(int length) throws Exception {
            for (String group : List.of("channels", "broadcasts")) {
                mvc.perform(get("/api/search/" + group).param("q", " " + "나".repeat(length) + "\u00a0"))
                        .andExpect(status().isOk());
            }
        }

        @Test
        @DisplayName("should accept both public searches when one character remains after trimming including nonbreaking spaces")
        void length1() throws Exception {
            accepts(1);
        }

        @Test
        @DisplayName("should accept both public searches when two characters remain after trimming")
        void length2() throws Exception {
            accepts(2);
        }

        @Test
        @DisplayName("should accept both public searches when twenty nine characters remain after trimming")
        void length29() throws Exception {
            accepts(29);
        }

        @Test
        @DisplayName("should accept both public searches when thirty characters remain after trimming")
        void length30() throws Exception {
            accepts(30);
        }

        @Test
        @DisplayName("should return 400 INVALID_INPUT from both searches when q is missing blank or thirty one characters")
        void invalidQueries() throws Exception {
            for (String group : List.of("channels", "broadcasts")) {
                String path = "/api/search/" + group;
                invalid(get(path));
                invalid(get(path).param("q", "  "));
                invalid(get(path).param("q", "x".repeat(31)));
            }
        }

        @Test
        @DisplayName("should return each title name or exact tag match once and only named channels when searching 롤 including overlapping matches and a 롤토체스 decoy")
        void matchOnce() throws Exception {
            long title = broadcast("가", "오늘 롤 한판", false);
            long name = broadcast("롤채널", "나", false);
            long tag = tagged("다", "제목", 1, "롤");
            long all = tagged("다른롤", "롤", 1, "롤", "롤토체스");
            long partial = tagged("라", "제목", 1, "롤토체스");

            assertThat(search.searchBroadcasts("롤", null).items()).extracting(BroadcastListItem::broadcastId)
                    .containsOnlyOnce(title, name, tag, all).doesNotContain(partial);
            mvc.perform(get("/api/search/channels").param("q", "롤"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.items[*].name", hasItems("롤채널", "다른롤")))
                    .andExpect(jsonPath("$.items[*].name", not(hasItems("가"))))
                    .andExpect(jsonPath("$.items[*].name", not(hasItems("다"))));
        }

        @Test
        @DisplayName("should find a LoL tag alone when searching lol")
        void englishTag() throws Exception {
            long id = tagged("첫째", "기타", 1, "LoL");
            assertThat(search.searchBroadcasts("lol", null).items()).extracting(BroadcastListItem::broadcastId)
                    .containsOnlyOnce(id);
        }

        @Test
        @DisplayName("should drop the tag only match and keep the title match once when both lose the matching tag before details")
        void recheckTag() throws Exception {
            long drop = tagged("첫째", "기타", 1, "롤");
            long keep = tagged("둘째", "롤 방송", 1, "롤");
            BroadcastMapper changing = mock(BroadcastMapper.class, delegatesTo(mapper));
            doAnswer(call -> {
                var candidates = mapper.findLiveSearchCandidates("롤");
                assertThat(candidates).extracting(BroadcastSearchCandidate::broadcastId).contains(drop, keep);
                removeTags(drop);
                removeTags(keep);
                return candidates;
            }).when(changing).findLiveSearchCandidates("롤");
            assertThat(new BroadcastSearchService(mock(ViewerSnapshot.class), changing).searchBroadcasts("롤", null)
                    .items()).extracting(BroadcastListItem::broadcastId).containsOnlyOnce(keep).doesNotContain(drop);
        }

    }

    private static final String EXPLORE = "/api/broadcasts/explore";

    private void invalid(MockHttpServletRequestBuilder request) throws Exception {
        mvc.perform(request).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_INPUT"));
    }

    private void removeTags(long id) {
        jdbc.update("DELETE FROM channel_tag WHERE channel_id = (SELECT channel_id FROM broadcast WHERE id = ?)", id);
    }

    private long tagged(String name, String title, long category, String... tags) {
        long id = broadcast(name, title, false);
        long channel = jdbc.queryForObject("SELECT channel_id FROM broadcast WHERE id = ?", Long.class, id);
        jdbc.update("UPDATE channel SET category_id = ? WHERE id = ?", category, channel);
        for (int i = 0; i < tags.length; i++) {
            jdbc.update("INSERT INTO channel_tag (channel_id, sort_order, name) VALUES (?, ?, ?)", channel, i, tags[i]);
        }
        return id;
    }

    @Nested
    class Explore {
        private String previousSnapshot;

        @BeforeEach
        void isolateSnapshot() {
            previousSnapshot = redis.opsForValue().getAndDelete(ViewerSnapshot.CURRENT_KEY);
        }

        @AfterEach
        void restoreSnapshot() {
            if (previousSnapshot != null) {
                redis.opsForValue().set(ViewerSnapshot.CURRENT_KEY, previousSnapshot);
            }
        }

        private final String[] tags = {"롤", "Ab", "한글123456789012", "게임1234567890123", "Solo"};

        private void matchesTags(int count, boolean duplicate) throws Exception {
            long id = tagged("게임", "방송", 1, tags);
            var request = get(EXPLORE);
            for (int i = 0; i < count; i++) {
                request.param("tag", " " + tags[i] + " ");
            }
            if (duplicate) request.param("tag", "solo");
            mvc.perform(request).andExpect(status().isOk())
                    .andExpect(jsonPath("$.items[*].broadcastId", hasItem((int) id)));
        }

        @Test
        @DisplayName("should return only live broadcasts in the selected category when a guest requests category one or two alone")
        void category() throws Exception {
            long one = tagged("첫째", "제목", 1);
            long two = tagged("둘째", "제목", 2);
            broadcast("셋째", "제목", false);
            long ended = tagged("종료", "제목", 1);
            jdbc.update("UPDATE broadcast SET ended_at = SYSTIMESTAMP WHERE id = ?", ended);
            for (int category : List.of(1, 2)) {
                mvc.perform(get(EXPLORE).param("categoryId", String.valueOf(category)))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.items[*].broadcastId", contains((int) (category == 1 ? one : two))))
                        .andExpect(jsonPath("$.items[0].category.id").value(category));
            }
        }

        @Test
        @DisplayName("should return only games with both exact tags ignoring case when category and two tags are combined")
        void combined() throws Exception {
            long id = tagged("첫째", "제목", 1, "롤", "솔랭", "LoL");
            tagged("둘째", "제목", 1, "롤", "솔랭");
            tagged("셋째", "제목", 1, "롤토체스", "LoL");
            tagged("넷째", "제목", 2, "롤", "LoL");
            mvc.perform(get(EXPLORE).param("categoryId", "1").param("tag", "롤", "lol"))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.items[*].broadcastId", contains((int) id)));
        }

        @Test
        @DisplayName("should accept 1 selected tags when the trimmed tag length is one")
        void validTags1() throws Exception {
            matchesTags(1, false);
        }

        @Test
        @DisplayName("should accept 2 selected tags when the trimmed tag length is two")
        void validTags2() throws Exception {
            matchesTags(2, false);
        }

        @Test
        @DisplayName("should accept 3 selected tags when the trimmed tag length is fourteen")
        void validTags3() throws Exception {
            matchesTags(3, false);
        }

        @Test
        @DisplayName("should accept 4 selected tags when the trimmed tag length is fifteen")
        void validTags4() throws Exception {
            matchesTags(4, false);
        }

        @Test
        @DisplayName("should accept five distinct tags when a sixth raw tag differs only by case")
        void validTags5() throws Exception {
            matchesTags(5, true);
        }

        @Test
        @DisplayName("should return 400 INVALID_INPUT when a tag is blank special jamo sixteen characters or a sixth distinct value")
        void invalidTags() throws Exception {
            for (String tag : List.of("", " ", "!", "ㄱ", "a".repeat(16), "a,b")) {
                invalid(get(EXPLORE).param("tag", tag));
            }
            invalid(get(EXPLORE).param("tag", tags).param("tag", "six"));
        }


        @Test
        @DisplayName("should return 400 INVALID_INPUT when no filter accompanies implicit or explicit viewer order")
        void emptyFilters() throws Exception {
            invalid(get(EXPLORE));
            invalid(get(EXPLORE).param("sort", "VIEWERS_DESC"));
        }

        @Test
        @DisplayName("should return 400 INVALID_INPUT when categoryId sort or cursor repeats even identically")
        void repeatParameters() throws Exception {
            String cursor = firstCursor();
            invalid(get(EXPLORE).param("categoryId", "1", "1"));
            invalid(get(EXPLORE).param("tag", "롤").param("sort", "VIEWERS_DESC", "VIEWERS_DESC"));
            invalid(filtered().param("cursor", cursor, cursor));
        }

        @Test
        @DisplayName("should return 400 INVALID_INPUT when category is blank negative zero fractional nonnumeric or overflowing")
        void badCategory() throws Exception {
            for (String value : List.of("", "-1", "0", "1.5", "문자", "9223372036854775808")) {
                invalid(get(EXPLORE).param("categoryId", value));
            }
        }

        @Test
        @DisplayName("should return 200 with no items when positive category ID does not exist")
        void missingCategory() throws Exception {
            mvc.perform(get(EXPLORE).param("categoryId", "999999999"))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.items").isEmpty())
                    .andExpect(jsonPath("$.hasMore").value(false)).andExpect(jsonPath("$.nextCursor").value(nullValue()));
        }

        @Test
        @DisplayName("should return 400 INVALID_INPUT when sort is empty or unsupported")
        void badSort() throws Exception {
            for (String sort : List.of("", "popular")) {
                invalid(get(EXPLORE).param("tag", "롤").param("sort", sort));
            }
        }


        @Test
        @DisplayName("should return A C B then B A C then C B A when each sort is requested for three broadcasts with counts three zero three")
        void threeSorts() throws Exception {
            long a = tagged("A", "제목", 1, "게임");
            long b = tagged("B", "제목", 1, "게임");
            long c = tagged("C", "제목", 1, "게임");
            List<Long> ids = List.of(a, b, c);
            LocalDateTime start = LocalDateTime.of(2026, 1, 1, 0, 0);
            long snapshot = System.currentTimeMillis();
            String rank = "viewers:" + snapshot + ":rank";
            String count = "viewers:" + snapshot + ":count";
            try {
                for (int i = 0; i < ids.size(); i++) {
                    long id = ids.get(i);
                    var started = start.plusSeconds(i);
                    jdbc.update("UPDATE broadcast SET started_at = ? WHERE id = ?", started, id);
                    int viewers = i == 1 ? 0 : 3;
                    redis.opsForZSet().add(rank, ViewerSnapshot.rankMember(id, started), viewers);
                    redis.opsForHash().put(count, String.valueOf(id), String.valueOf(viewers));
                }
                redis.opsForValue().set(ViewerSnapshot.CURRENT_KEY, String.valueOf(snapshot));
                mvc.perform(get(EXPLORE).param("tag", "게임").param("sort", "VIEWERS_DESC"))
                        .andExpect(status().isOk()).andExpect(jsonPath("$.items[*].broadcastId", contains((int) a, (int) c, (int) b)));
                mvc.perform(get(EXPLORE).param("tag", "게임").param("sort", "VIEWERS_ASC"))
                        .andExpect(status().isOk()).andExpect(jsonPath("$.items[*].broadcastId", contains((int) b, (int) a, (int) c)));
                mvc.perform(get(EXPLORE).param("tag", "게임").param("sort", "LATEST"))
                        .andExpect(status().isOk()).andExpect(jsonPath("$.items[*].broadcastId", contains((int) c, (int) b, (int) a)));
            } finally {
                redis.delete(List.of(rank, count, ViewerSnapshot.CURRENT_KEY));
            }
        }

        @Test
        @DisplayName("should reject a cursor from another sort or malformed latest cursor when requesting sorted pagination")
        void wrongSortCursor() throws Exception {
            String cursor = firstCursor();
            invalid(filtered().param("sort", "LATEST").param("cursor", cursor));
            String json = mvc.perform(filtered().param("sort", "LATEST")).andExpect(status().isOk())
                    .andExpect(jsonPath("$.nextCursor").isNotEmpty()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
            String latest = JsonPath.read(json, "$.nextCursor");
            invalid(filtered().param("sort", "VIEWERS_ASC").param("cursor", latest));
            invalid(filtered().param("sort", "LATEST").param("cursor", latest + "x"));
        }
        private MockHttpServletRequestBuilder filtered() {
            return get(EXPLORE).param("categoryId", "1").param("tag", "솔랭", "LoL");
        }

        private String firstCursor() throws Exception {
            for (int i = 0; i < 21; i++) {
                tagged("방송" + i, "제목", 1, "LoL", "솔랭");
            }
            String json = mvc.perform(filtered()).andExpect(status().isOk())
                    .andExpect(jsonPath("$.items.length()").value(20))
                    .andExpect(jsonPath("$.hasMore").value(true))
                    .andExpect(jsonPath("$.nextCursor").isNotEmpty())
                    .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
            return JsonPath.read(json, "$.nextCursor");
        }

        @Test
        @DisplayName("should return 400 INVALID_INPUT when a cursor is empty malformed or from another category or tag set")
        void badCursor() throws Exception {
            String cursor = firstCursor();
            for (String malformed : List.of("", "invalid", cursor + "x")) {
                invalid(filtered().param("cursor", malformed));
            }
            invalid(get(EXPLORE).param("categoryId", "2").param("tag", "솔랭", "LoL").param("cursor", cursor));
            invalid(get(EXPLORE).param("categoryId", "1").param("tag", "LoL").param("cursor", cursor));
        }

        @Test
        @DisplayName("should continue from the same position when tag order case duplicates or explicit default sort change")
        void equivalentFilters() throws Exception {
            String cursor = firstCursor();
            mvc.perform(get(EXPLORE).param("categoryId", "1").param("tag", "lol", "솔랭", "LOL")
                            .param("sort", "VIEWERS_DESC").param("cursor", cursor))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.items.length()").value(1))
                    .andExpect(jsonPath("$.hasMore").value(false));
        }

    }

    @Nested
    class ExploreBroadcasts {
        @Test
        @DisplayName("should choose the first twenty of all matching candidates with category and tags retained when changing to ascending or latest order")
        void combinedSorted() {
            List<Long> ids = IntStream.rangeClosed(1, 21)
                    .mapToObj(i -> tagged("방송" + i, "제목", 1, "전설게임", "솔랭")).toList();
            long wrongTag = tagged("태그 밖", "제목", 1, "솔랭");
            long wrongCategory = tagged("카테고리 밖", "제목", 2, "전설게임", "솔랭");
            LocalDateTime start = LocalDateTime.of(2026, 1, 1, 0, 0);
            for (int i = 0; i < ids.size(); i++) {
                jdbc.update("UPDATE broadcast SET started_at = ? WHERE id = ?", start.plusSeconds(i), ids.get(i));
            }
            jdbc.update("UPDATE broadcast SET started_at = ? WHERE id IN (?, ?)", start.plusMinutes(1), wrongTag, wrongCategory);
            ViewerSnapshot snapshot = mock(ViewerSnapshot.class);
            when(snapshot.currentSnapshot()).thenReturn(Optional.of(7L));
            when(snapshot.isSearchSnapshotAlive(7L)).thenReturn(true);
            when(snapshot.readSearchCounts(eq(7L), anyList())).thenAnswer(call -> {
                List<Long> candidates = call.getArgument(1);
                return candidates.stream().collect(Collectors.toMap(id -> id, id -> (long) ids.indexOf(id) + 1));
            });
            var service = new BroadcastSearchService(snapshot, mapper);
            for (String sort : List.of("VIEWERS_ASC", "LATEST")) {
                var first = service.exploreBroadcasts(new BroadcastExploreRequest("1", List.of("전설게임", "솔랭"), sort, null));
                List<Long> expected = sort.equals("LATEST") ? ids.reversed() : ids;
                assertThat(first.items()).extracting(BroadcastListItem::broadcastId)
                        .containsExactlyElementsOf(expected.subList(0, 20));
                assertThat(first.hasMore()).isTrue();
                var next = service.exploreBroadcasts(new BroadcastExploreRequest("1", List.of("전설게임", "솔랭"), sort, first.nextCursor()));
                assertThat(next.items()).extracting(BroadcastListItem::broadcastId).containsExactly(expected.getLast());
            }
        }

        @Test
        @DisplayName("should return the sole globally ranked twenty-first matching broadcast from an actual snapshot when the top twenty live broadcasts fail the filter, with one candidate query, one detail query and one count batch")
        void sparseSnapshot() {
            List<Long> ids = IntStream.rangeClosed(1, 20)
                    .mapToObj(i -> tagged("상위" + i, "제목", 1, "다른게임")).toList();
            long matching = tagged("일치", "제목", 1, "전설게임");
            long snapshotId = System.currentTimeMillis();
            String rankKey = "viewers:" + snapshotId + ":rank";
            String countKey = "viewers:" + snapshotId + ":count";
            String previous = redis.opsForValue().get(ViewerSnapshot.CURRENT_KEY);
            ViewerSnapshot actualSnapshot = new ViewerSnapshot(redis);
            LocalDateTime startedAt = LocalDateTime.of(2026, 1, 1, 0, 0);
            try {
                for (int i = 0; i < ids.size(); i++) {
                    long id = ids.get(i);
                    long count = 21 - i;
                    redis.opsForZSet().add(rankKey, ViewerSnapshot.rankMember(id, startedAt), count);
                    redis.opsForHash().put(countKey, String.valueOf(id), String.valueOf(count));
                }
                redis.opsForZSet().add(rankKey, ViewerSnapshot.rankMember(matching, startedAt), 1);
                redis.opsForHash().put(countKey, String.valueOf(matching), "1");
                redis.opsForValue().set(ViewerSnapshot.CURRENT_KEY, String.valueOf(snapshotId));
                assertThat(actualSnapshot.rank(snapshotId, 0, 20))
                        .extracting(RankedBroadcast::broadcastId).containsExactlyElementsOf(ids);
                assertThat(actualSnapshot.rank(snapshotId, 20, 1))
                        .extracting(RankedBroadcast::broadcastId).containsExactly(matching);

                ViewerSnapshot snapshot = mock(ViewerSnapshot.class, delegatesTo(actualSnapshot));
                BroadcastMapper queried = mock(BroadcastMapper.class, delegatesTo(mapper));
                var filter = new BroadcastExploreFilter(1L, List.of("전설게임"), "VIEWERS_DESC");
                var service = new BroadcastSearchService(snapshot, queried);
                var result = service.exploreBroadcasts(new BroadcastExploreRequest("1", filter.tags(), null, null));

                assertThat(result.snapshot()).isEqualTo(snapshotId);
                assertThat(result.items()).extracting(BroadcastListItem::broadcastId).containsExactly(matching);
                assertThat(result.items()).extracting(BroadcastListItem::viewerCount).containsExactly(1L);
                assertThat(result.hasMore()).isFalse();
                assertThat(result.nextCursor()).isNull();
                verify(queried).findLiveExploreCandidates(filter);
                verify(queried).findLiveExploreRows(List.of(matching), filter);
                verifyNoMoreInteractions(queried);
                verify(snapshot).readSearchCounts(eq(snapshotId), anyList());
                verify(snapshot).readSearchCounts(snapshotId, List.of(matching));
            } finally {
                redis.delete(List.of(rankKey, countKey));
                if (previous == null) {
                    redis.delete(ViewerSnapshot.CURRENT_KEY);
                } else {
                    redis.opsForValue().set(ViewerSnapshot.CURRENT_KEY, previous);
                }
            }
        }

        @Test
        @DisplayName("should read counts together and continue after twenty without refilling when the first twenty of twenty one end or lose tags before details")
        void lostDetails() throws Exception {
            List<Long> ids = IntStream.rangeClosed(1, 21)
                    .mapToObj(i -> tagged("방송" + i, "제목", 1, "전설게임")).toList();
            ViewerSnapshot snapshot = mock(ViewerSnapshot.class);
            when(snapshot.currentSnapshot()).thenReturn(Optional.of(7L));
            when(snapshot.isSearchSnapshotAlive(7L)).thenReturn(true);
            when(snapshot.readSearchCounts(eq(7L), anyList()))
                    .thenAnswer(call -> {
                        List<Long> candidates = call.getArgument(1);
                        return candidates.stream().collect(Collectors.toMap(id -> id,
                                id -> 21L - ids.indexOf(id)));
                    });
            BroadcastMapper changing = mock(BroadcastMapper.class, delegatesTo(mapper));
            var filter = new BroadcastExploreFilter(1L, List.of("전설게임"), "VIEWERS_DESC");
            doAnswer(call -> {
                for (long id : ids.subList(0, 10)) {
                    jdbc.update("UPDATE broadcast SET ended_at = SYSTIMESTAMP WHERE id = ?", id);
                }
                ids.subList(10, 20).forEach(BroadcastSearchIntegrationTest.this::removeTags);
                return mapper.findLiveExploreRows(ids.subList(0, 20), filter);
            }).when(changing).findLiveExploreRows(ids.subList(0, 20), filter);

            var service = new BroadcastSearchService(snapshot, changing);
            var first = service.exploreBroadcasts(new BroadcastExploreRequest("1", filter.tags(), null, null));
            assertThat(first.items()).isEmpty();
            assertThat(first.hasMore()).isTrue();
            assertThat(first.nextCursor()).isNotBlank();
            verify(snapshot).readSearchCounts(eq(7L),
                    argThat(batch -> batch.size() == 21 && batch.containsAll(ids)));
            verify(changing).findLiveExploreCandidates(filter);
            verify(changing).findLiveExploreRows(ids.subList(0, 20), filter);
            verifyNoMoreInteractions(changing);
            var next = service.exploreBroadcasts(new BroadcastExploreRequest("1", filter.tags(), null, first.nextCursor()));
            assertThat(next.items()).extracting(BroadcastListItem::broadcastId).containsExactly(ids.get(20));
            assertThat(next.hasMore()).isFalse();
            assertThat(next.nextCursor()).isNull();
        }

    }

    @Nested
    @DisplayName("searchBroadcasts")
    class SearchBroadcasts {
        @Test
        @DisplayName("should serve anonymous broadcast search with a trimmed valid query when the first request omits the cursor")
        void servesAnonymousSearch() throws Exception {
            long id = broadcast("CaseSearchFixture", "진행 중", false);

            String previous = redis.opsForValue().getAndDelete(ViewerSnapshot.CURRENT_KEY);
            try {
                mvc.perform(get("/api/search/broadcasts").param("q", "  CAseSEARCHFixture  "))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.snapshot").value(nullValue()))
                        .andExpect(jsonPath("$.items[0].broadcastId").value(id))
                        .andExpect(jsonPath("$.items[0].title").value("진행 중"))
                        .andExpect(jsonPath("$.items[0].viewerCount").doesNotExist())
                        .andExpect(jsonPath("$.hasMore").value(false))
                        .andExpect(jsonPath("$.nextCursor").value(nullValue()));
                mvc.perform(get("/api/search/broadcasts").param("q", "a"))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.items[*].broadcastId", hasItem((int) id)));
            } finally {
                if (previous != null) {
                    redis.opsForValue().set(ViewerSnapshot.CURRENT_KEY, previous);
                }
            }
        }

        @ParameterizedTest
        @NullSource
        @ValueSource(strings = {"   ", "1234567890123456789012345678901"})
        @DisplayName("should return HTTP 400 and INVALID_INPUT for a missing, blank, or thirty one character query")
        void rejectsInvalidQueries(String query) throws Exception {
            MockHttpServletRequestBuilder request = get("/api/search/broadcasts");
            if (query != null) {
                request.param("q", query);
            }

            mvc.perform(request)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("INVALID_INPUT"));
        }

        @Test
        @Transactional(propagation = Propagation.NOT_SUPPORTED)
        @DisplayName("should omit the live broadcast when a latch pauses the search after candidate selection, the streamer commits a title that no longer matches, and detail lookup resumes")
        void omitsBroadcastWithRenamedTitle() throws Exception {
            String query = UUID.randomUUID().toString().substring(0, 12);
            long id = transactions.execute(status -> broadcast("방송 채널", "게임 " + query, false));
            long memberId = jdbc.queryForObject("""
                    SELECT c.member_id FROM channel c JOIN broadcast b ON b.channel_id = c.id WHERE b.id = ?
                    """, Long.class, id);
            try (var executor = Executors.newSingleThreadExecutor()) {
                CountDownLatch candidatesRead = new CountDownLatch(1);
                CountDownLatch titleCommitted = new CountDownLatch(1);
                BroadcastMapper pausedMapper = mock(BroadcastMapper.class, delegatesTo(mapper));
                doAnswer(call -> {
                    List<BroadcastSearchCandidate> candidates = mapper.findLiveSearchCandidates(query);
                    assertThat(candidates).extracting(BroadcastSearchCandidate::broadcastId).containsExactly(id);
                    candidatesRead.countDown();
                    assertThat(titleCommitted.await(10, TimeUnit.SECONDS)).as("title committed before detail lookup").isTrue();
                    return candidates;
                }).when(pausedMapper).findLiveSearchCandidates(query);
                var search = new BroadcastSearchService(mock(ViewerSnapshot.class), pausedMapper);
                var result = executor.submit(() -> search.searchBroadcasts(query, null));

                try {
                    assertThat(candidatesRead.await(10, TimeUnit.SECONDS)).as("candidate lookup completed").isTrue();
                    transactions.executeWithoutResult(status -> channels.updateTitle(memberId, new UpdateTitleRequest("음악")));
                    assertThat(jdbc.queryForObject("SELECT title FROM channel WHERE member_id = ?", String.class, memberId))
                            .isEqualTo("음악");
                } finally {
                    titleCommitted.countDown();
                }

                assertThat(result.get(10, TimeUnit.SECONDS).items()).isEmpty();
            } finally {
                transactions.executeWithoutResult(status -> {
                    jdbc.update("DELETE FROM broadcast WHERE id = ?", id);
                    jdbc.update("DELETE FROM channel WHERE member_id = ?", memberId);
                    jdbc.update("DELETE FROM member WHERE id = ?", memberId);
                });
            }
        }
    }

    @Nested
    @DisplayName("findLiveSearchCandidates")
    class FindLiveSearchCandidates {
        @Test
        @DisplayName("should return each active title or channel match once when the query differs in case and ended rows also match")
        void searchesActiveCandidates() {
            long title = broadcast("제목 방송 채널", "MixedNeedle Title", false);
            long name = broadcast("MixedNeedle Channel", "다른 제목", false);
            long both = broadcast("MixedNeedle Both", "MixedNeedle", false);
            broadcast("MixedNeedle Ended", "MixedNeedle", true);

            assertThat(mapper.findLiveSearchCandidates("mixedNEEDLE")).extracting(BroadcastSearchCandidate::broadcastId)
                    .containsExactlyInAnyOrder(title, name, both);
        }

        @Test
        @DisplayName("should match the default broadcast title when the channel has no configured title")
        void matchesDefaultTitle() {
            String channelName = "기본 " + UUID.randomUUID().toString().substring(0, 8);
            long match = broadcast(channelName, null, false);
            broadcast("설정 " + channelName, "다른 제목", false);

            assertThat(mapper.findLiveSearchCandidates(channelName + "의 방송")).extracting(BroadcastSearchCandidate::broadcastId)
                    .containsExactly(match);
        }

        @Test
        @DisplayName("should treat percent and underscore as literal characters when the query contains SQL wildcard characters")
        void matchesLiteralWildcards() {
            long match = broadcast("문자 %_ 후보", "제목", false);
            broadcast("문자 12 후보", "다른 제목", false);

            assertThat(mapper.findLiveSearchCandidates("%_")).extracting(BroadcastSearchCandidate::broadcastId)
                    .containsExactly(match);
        }
    }

    private long broadcast(String name, String title, boolean ended) {
        String key = UUID.randomUUID().toString().substring(0, 12);
        String email = key + "@example.test";
        jdbc.update("INSERT INTO member (email, password_hash, nickname, role) VALUES (?, 'fixture', ?, 'STREAMER')",
                email, key);
        Long member = jdbc.queryForObject("SELECT id FROM member WHERE email = ?", Long.class, email);
        jdbc.update("INSERT INTO channel (member_id, name, title) VALUES (?, ?, ?)", member, name, title);
        Long channel = jdbc.queryForObject("SELECT id FROM channel WHERE member_id = ?", Long.class, member);
        jdbc.update("INSERT INTO broadcast (channel_id) VALUES (?)", channel);
        if (ended) {
            jdbc.update("UPDATE broadcast SET ended_at = SYSTIMESTAMP WHERE channel_id = ?", channel);
        }
        return jdbc.queryForObject("SELECT id FROM broadcast WHERE channel_id = ?", Long.class, channel);
    }
}
