package com.livestream.channel;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.livestream.TestcontainersConfiguration;
import com.livestream.UniqueSuffix;
import com.livestream.common.error.BusinessException;
import com.livestream.common.error.ErrorCode;
import com.livestream.follow.FollowService;
import com.livestream.follow.FollowingChannel;
import com.livestream.member.LoginMember;
import com.livestream.member.Member;
import com.livestream.member.MemberMapper;
import com.livestream.member.MemberService;
import com.livestream.member.Role;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.OptionalInt;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

// 진짜 Oracle·Redis로 본다. 이미지 폴더(/channel-images)는 Docker 안에만 있어, 파일을 다루는 객체만 임시 폴더로 직접 만든다.
// DB와 Redis를 테스트끼리 같이 쓰므로 채널은 매번 새로 만든다
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class ChannelImageIntegrationTest {

    private static final String JPEG = "image/jpeg";

    @TempDir
    private Path directory;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ChannelMapper channelMapper;

    @Autowired
    private ChannelService channelService;

    @Autowired
    private MemberMapper memberMapper;

    @Autowired
    private MemberService memberService;

    @Autowired
    private FollowService followService;

    @Autowired
    private StudioTermsService studioTermsService;

    @Autowired
    private StringRedisTemplate redis;

    private ChannelImageService service;

    @BeforeEach
    void setUp() {
        service = serviceStoringIn(directory);
    }

    private ChannelImageService serviceStoringIn(Path folder) {
        return new ChannelImageService(channelMapper, channelService, new ChannelImageRateLimiter(redis),
                new ChannelImageFiles(folder));
    }

    private Member newMember(Role role) {
        String suffix = UniqueSuffix.next();
        Member member = new Member("img" + suffix + "@example.com", "hash", "그림" + suffix, role);
        memberMapper.insert(member);
        return member;
    }

    private Channel newChannel() {
        Member member = newMember(Role.STREAMER);
        Channel channel = new Channel(member.getId(), member.getNickname(), "안녕하세요");
        channelMapper.insert(channel);
        return channel;
    }

    private ChannelResponse upload(Channel channel, ChannelImageKind kind, byte[] body) {
        return service.upload(channel.getMemberId(), kind, JPEG, new ByteArrayInputStream(body));
    }

    private static void assertRejected(ErrorCode code, org.assertj.core.api.ThrowableAssert.ThrowingCallable call) {
        assertThatThrownBy(call)
                .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.getCode()).isEqualTo(code));
    }

    private List<String> storedFiles() throws Exception {
        try (var listed = Files.list(directory)) {
            return listed.map(file -> file.getFileName().toString()).toList();
        }
    }

    private ChannelImages imagesOf(Channel channel) {
        return channelService.find(channel.getId()).images();
    }

    // 같은 순간에 시작한 결과를 모은다
    private static <T> List<T> atTheSameTime(List<Callable<T>> calls) throws Exception {
        CountDownLatch start = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(calls.size())) {
            List<Future<T>> futures = new ArrayList<>();
            for (Callable<T> call : calls) {
                futures.add(pool.submit(() -> {
                    start.await();
                    return call.call();
                }));
            }
            start.countDown();
            List<T> results = new ArrayList<>();
            for (Future<T> future : futures) {
                results.add(future.get());
            }
            return results;
        }
    }

    @Nested
    @DisplayName("ChannelImageService.upload")
    class Upload {

        @Test
        @DisplayName("should store the image and change only the profile of the caller's channel when a streamer uploads a profile")
        void storesProfile() throws Exception {
            Channel mine = newChannel();
            Channel other = newChannel();

            ChannelResponse response = upload(mine, ChannelImageKind.PROFILE, ChannelImageSamples.jpeg(320, 320));

            String name = response.images().profile();
            assertThat(response.id()).isEqualTo(mine.getId());
            assertThat(storedFiles()).containsExactly(name + ".jpg");
            assertThat(imagesOf(mine)).isEqualTo(new ChannelImages(name, null, null));
            assertThat(imagesOf(other)).isEqualTo(new ChannelImages(null, null, null));
        }

        @Test
        @DisplayName("should answer with a new name and keep the banner, the channel name and the description when a profile is replaced")
        void replacesOnlyProfile() {
            Channel channel = newChannel();
            String banner = upload(channel, ChannelImageKind.BANNER, ChannelImageSamples.jpeg(1200, 300)).images().banner();
            String first = upload(channel, ChannelImageKind.PROFILE, ChannelImageSamples.jpeg(320, 320)).images().profile();

            ChannelResponse replaced = upload(channel, ChannelImageKind.PROFILE, ChannelImageSamples.jpeg(80, 80));

            assertThat(replaced.images().profile()).isNotNull().isNotEqualTo(first);
            assertThat(replaced.images().banner()).isNotNull().isEqualTo(banner);
            assertThat(replaced.name()).isEqualTo(channel.getName());
            assertThat(replaced.description()).isEqualTo("안녕하세요");
            assertThat(replaced.replaySetting()).isEqualTo(ReplaySetting.AUTO);
            assertThat(channelService.findMine(channel.getMemberId())).isEqualTo(replaced);
            ChannelResponse publicResponse = channelService.find(channel.getId());
            assertThat(publicResponse.replaySetting()).isNull();
            assertThat(publicResponse).isEqualTo(new ChannelResponse(replaced.id(), replaced.name(),
                    replaced.description(), replaced.live(), replaced.title(), replaced.demo(), replaced.followerCount(),
                    replaced.viewerCount(), replaced.category(), replaced.tags(), replaced.links(), replaced.images(), null));
        }

        @Test
        @DisplayName("should store a 1280x720 file and change only the preview of the caller's channel when a streamer uploads a preview")
        void storesPreview() throws Exception {
            Channel mine = newChannel();
            Channel other = newChannel();

            ChannelResponse response = upload(mine, ChannelImageKind.PREVIEW, ChannelImageSamples.jpeg(1280, 720));

            String name = response.images().preview();
            assertThat(name).isNotNull();
            assertThat(storedFiles()).containsExactly(name + ".jpg");
            var stored = ImageIO.read(directory.resolve(name + ".jpg").toFile());
            assertThat(tuple(stored.getWidth(), stored.getHeight())).isEqualTo(tuple(1280, 720));
            assertThat(imagesOf(mine)).isEqualTo(new ChannelImages(null, name, null));
            assertThat(imagesOf(other)).isEqualTo(new ChannelImages(null, null, null));
        }

        @Test
        @DisplayName("should answer with a new preview name and keep the profile and the banner when a preview is replaced")
        void replacesOnlyPreview() {
            Channel channel = newChannel();
            String profile = upload(channel, ChannelImageKind.PROFILE, ChannelImageSamples.jpeg(320, 320)).images().profile();
            String banner = upload(channel, ChannelImageKind.BANNER, ChannelImageSamples.jpeg(1200, 300)).images().banner();
            String first = upload(channel, ChannelImageKind.PREVIEW, ChannelImageSamples.jpeg(1280, 720)).images().preview();

            ChannelImages replaced = upload(channel, ChannelImageKind.PREVIEW, ChannelImageSamples.jpeg(320, 180)).images();

            assertThat(replaced.preview()).isNotNull().isNotEqualTo(first);
            assertThat(replaced).isEqualTo(new ChannelImages(profile, replaced.preview(), banner));
            assertThat(imagesOf(channel)).isEqualTo(replaced);
        }

        @Test
        @DisplayName("should count the three kinds together and reject every kind when five uploads were made in a minute")
        void countsKindsTogether() {
            Channel channel = newChannel();
            upload(channel, ChannelImageKind.PREVIEW, ChannelImageSamples.jpeg(320, 180));
            upload(channel, ChannelImageKind.PREVIEW, ChannelImageSamples.jpeg(320, 180));
            upload(channel, ChannelImageKind.BANNER, ChannelImageSamples.jpeg(300, 75));
            upload(channel, ChannelImageKind.PROFILE, ChannelImageSamples.jpeg(80, 80));
            ChannelImages fifth = upload(channel, ChannelImageKind.PROFILE, ChannelImageSamples.jpeg(80, 80)).images();

            assertRejected(ErrorCode.IMAGE_RATE_LIMITED,
                    () -> upload(channel, ChannelImageKind.PREVIEW, ChannelImageSamples.jpeg(320, 180)));
            assertRejected(ErrorCode.IMAGE_RATE_LIMITED,
                    () -> upload(channel, ChannelImageKind.BANNER, ChannelImageSamples.jpeg(300, 75)));
            assertRejected(ErrorCode.IMAGE_RATE_LIMITED,
                    () -> upload(channel, ChannelImageKind.PROFILE, ChannelImageSamples.jpeg(80, 80)));
            assertThat(imagesOf(channel)).isEqualTo(fifth);
        }

        @Test
        @DisplayName("should reject with IMAGE_INVALID and leave the channel and the folder unchanged when the size or the ratio is wrong")
        void rejectsWrongSize() throws Exception {
            Channel channel = newChannel();
            ChannelImages before = upload(channel, ChannelImageKind.PROFILE, ChannelImageSamples.jpeg(320, 320)).images();

            for (byte[] wrong : List.of(ChannelImageSamples.jpeg(321, 321), ChannelImageSamples.jpeg(320, 200),
                    ChannelImageSamples.jpeg(79, 79), "not a jpeg".getBytes(StandardCharsets.UTF_8))) {
                assertRejected(ErrorCode.IMAGE_INVALID, () -> upload(channel, ChannelImageKind.PROFILE, wrong));
            }

            assertThat(imagesOf(channel)).isEqualTo(before);
            assertThat(storedFiles()).containsExactly(before.profile() + ".jpg");
        }

        @Test
        @DisplayName("should reject a valid image after five invalid ones but still allow deleting")
        void countsInvalidOnes() {
            Channel channel = newChannel();
            byte[] invalid = "not a jpeg".getBytes(StandardCharsets.UTF_8);
            for (int i = 0; i < 5; i++) {
                assertRejected(ErrorCode.IMAGE_INVALID, () -> upload(channel, ChannelImageKind.PROFILE, invalid));
            }

            assertRejected(ErrorCode.IMAGE_RATE_LIMITED,
                    () -> upload(channel, ChannelImageKind.BANNER, ChannelImageSamples.jpeg(1200, 300)));
            assertThat(service.delete(channel.getMemberId(), ChannelImageKind.BANNER).id()).isEqualTo(channel.getId());
        }

        @Test
        @DisplayName("should reject with IMAGE_STORE_UNAVAILABLE and keep the previous image when the folder cannot be written")
        void rejectsWithoutFolder() {
            Channel channel = newChannel();
            ChannelImages before = upload(channel, ChannelImageKind.PROFILE, ChannelImageSamples.jpeg(320, 320)).images();
            ChannelImageService broken = serviceStoringIn(directory.resolve("missing"));

            assertRejected(ErrorCode.IMAGE_STORE_UNAVAILABLE, () -> broken.upload(channel.getMemberId(),
                    ChannelImageKind.PROFILE, JPEG, new ByteArrayInputStream(ChannelImageSamples.jpeg(320, 320))));

            assertThat(imagesOf(channel)).isEqualTo(before);
        }
    }

    @Nested
    @DisplayName("ChannelImageService.delete")
    class Delete {

        @Test
        @DisplayName("should clear only the given kind and answer the same when it is already empty")
        void clearsKind() {
            Channel channel = newChannel();
            upload(channel, ChannelImageKind.PROFILE, ChannelImageSamples.jpeg(320, 320));
            String banner = upload(channel, ChannelImageKind.BANNER, ChannelImageSamples.jpeg(1200, 300)).images().banner();

            ChannelResponse deleted = service.delete(channel.getMemberId(), ChannelImageKind.PROFILE);
            ChannelResponse again = service.delete(channel.getMemberId(), ChannelImageKind.PROFILE);

            assertThat(deleted.images()).isEqualTo(new ChannelImages(null, null, banner));
            assertThat(again).isEqualTo(deleted);
            assertThat(imagesOf(channel)).isEqualTo(new ChannelImages(null, null, banner));
        }

        @Test
        @DisplayName("should clear only the banner and keep the profile when the banner is deleted")
        void clearsBanner() {
            Channel channel = newChannel();
            String profile = upload(channel, ChannelImageKind.PROFILE, ChannelImageSamples.jpeg(320, 320)).images().profile();
            upload(channel, ChannelImageKind.BANNER, ChannelImageSamples.jpeg(1200, 300));
            assertThat(profile).isNotNull();
            assertThat(imagesOf(channel).banner()).isNotNull();

            ChannelResponse deleted = service.delete(channel.getMemberId(), ChannelImageKind.BANNER);

            assertThat(deleted.images()).isEqualTo(new ChannelImages(profile, null, null));
            assertThat(imagesOf(channel)).isEqualTo(new ChannelImages(profile, null, null));
        }

        @Test
        @DisplayName("should clear only the preview and answer the same when it is already empty")
        void clearsPreview() {
            Channel channel = newChannel();
            String profile = upload(channel, ChannelImageKind.PROFILE, ChannelImageSamples.jpeg(320, 320)).images().profile();
            String banner = upload(channel, ChannelImageKind.BANNER, ChannelImageSamples.jpeg(1200, 300)).images().banner();
            assertThat(upload(channel, ChannelImageKind.PREVIEW, ChannelImageSamples.jpeg(1280, 720)).images().preview()).isNotNull();

            ChannelResponse deleted = service.delete(channel.getMemberId(), ChannelImageKind.PREVIEW);
            ChannelResponse again = service.delete(channel.getMemberId(), ChannelImageKind.PREVIEW);

            assertThat(deleted.images()).isEqualTo(new ChannelImages(profile, null, banner));
            assertThat(again).isEqualTo(deleted);
            assertThat(imagesOf(channel)).isEqualTo(new ChannelImages(profile, null, banner));
        }
    }

    // 정확히 60초·24시간은 보지 않는다. Docker의 Redis 시계가 1초 남짓 뒤로 가기도 한다
    @Nested
    @DisplayName("ChannelImageRateLimiter.check")
    class RateLimit {

        private final long channelId = System.nanoTime();
        private ChannelImageRateLimiter api1;
        private ChannelImageRateLimiter api2;

        @BeforeEach
        void twoServers() {
            api1 = new ChannelImageRateLimiter(redis);
            api2 = new ChannelImageRateLimiter(redis);
        }

        private String key() {
            return ChannelImageRateLimiter.KEY_PREFIX + channelId;
        }

        // age만큼 전에 올린 기록 count개
        private void uploaded(int count, Duration age) {
            long now = redis.execute((RedisCallback<Long>) connection -> connection.serverCommands().time());
            for (int i = 0; i < count; i++) {
                redis.opsForZSet().add(key(), "seed-" + age + "-" + i, now - age.toMillis());
            }
        }

        @Test
        @DisplayName("should allow five uploads in a minute and reject the sixth without recording it when two servers share the count")
        void fivePerMinute() {
            for (int i = 0; i < 5; i++) {
                (i % 2 == 0 ? api1 : api2).check(channelId);
            }

            assertRejected(ErrorCode.IMAGE_RATE_LIMITED, () -> api1.check(channelId));
            assertRejected(ErrorCode.IMAGE_RATE_LIMITED, () -> api2.check(channelId));
            assertThat(redis.opsForZSet().zCard(key())).isEqualTo(5);
        }

        @Test
        @DisplayName("should reject while five uploads are 55 seconds old and allow when they are 65 seconds old")
        void minutePasses() {
            uploaded(5, Duration.ofSeconds(55));
            assertRejected(ErrorCode.IMAGE_RATE_LIMITED, () -> api1.check(channelId));

            redis.delete(key());
            uploaded(5, Duration.ofSeconds(65));
            api1.check(channelId);
            assertThat(redis.opsForZSet().zCard(key())).isEqualTo(6);
        }

        @Test
        @DisplayName("should reject the 21st upload in 24 hours and allow it when the oldest one has passed 24 hours")
        void twentyPerDay() {
            uploaded(19, Duration.ofHours(2));
            uploaded(1, Duration.ofHours(24).minusSeconds(5));
            assertRejected(ErrorCode.IMAGE_RATE_LIMITED, () -> api1.check(channelId));

            redis.delete(key());
            uploaded(19, Duration.ofHours(2));
            uploaded(1, Duration.ofHours(24).plusSeconds(5));
            api1.check(channelId);
            assertThat(redis.opsForZSet().zCard(key())).isEqualTo(20);
        }

        @Test
        @DisplayName("should allow exactly five when ten uploads arrive at the same time")
        void concurrentUploads() throws Exception {
            List<Callable<Boolean>> uploads = new ArrayList<>();
            for (int i = 0; i < 10; i++) {
                ChannelImageRateLimiter api = i % 2 == 0 ? api1 : api2;
                uploads.add(() -> {
                    try {
                        api.check(channelId);
                        return true;
                    } catch (BusinessException limited) {
                        return false;
                    }
                });
            }

            assertThat(atTheSameTime(uploads)).filteredOn(allowed -> allowed).hasSize(5);
        }

        @Test
        @DisplayName("should keep other channels open when one channel has used up its uploads")
        void otherChannels() {
            uploaded(5, Duration.ofSeconds(1));
            assertRejected(ErrorCode.IMAGE_RATE_LIMITED, () -> api1.check(channelId));

            assertThatCode(() -> api1.check(channelId + 1)).doesNotThrowAnyException();
        }
    }

    @Nested
    @DisplayName("ChannelImagePurger.purge")
    class Purge {

        // 앞선 테스트가 남긴 잠금을 지운다(풀지 않는 잠금이라 남아 있다)
        @BeforeEach
        void releaseLock() {
            redis.delete(ChannelImagePurger.LOCK_KEY);
        }

        private ChannelImagePurger purger() {
            return new ChannelImagePurger(channelMapper, new ChannelImageFiles(directory), redis);
        }

        private void file(String name, Duration age) throws Exception {
            Path file = Files.write(directory.resolve(name), new byte[] {1});
            Files.setLastModifiedTime(file, FileTime.from(Instant.now().minus(age)));
        }

        @Test
        @DisplayName("should delete only the unused files made 61 minutes ago when a used file, old unused files and an unused file made 59 minutes ago exist")
        void deletesOldUnused() throws Exception {
            Channel channel = newChannel();
            String profile = upload(channel, ChannelImageKind.PROFILE, ChannelImageSamples.jpeg(320, 320)).images().profile();
            String banner = upload(channel, ChannelImageKind.BANNER, ChannelImageSamples.jpeg(1200, 300)).images().banner();
            file(profile + ".jpg", Duration.ofMinutes(61));
            file(banner + ".jpg", Duration.ofMinutes(61));
            file("oldoldoldoldoldoldold1.jpg", Duration.ofMinutes(61));
            file(".leftover.tmp", Duration.ofMinutes(61));
            file("newnewnewnewnewnewnew1.jpg", Duration.ofMinutes(59));

            OptionalInt deleted = purger().purge();

            assertThat(deleted).hasValue(2);
            assertThat(storedFiles()).containsExactlyInAnyOrder(profile + ".jpg", banner + ".jpg",
                    "newnewnewnewnewnewnew1.jpg");
        }

        @Test
        @DisplayName("should keep the preview in use and delete the replaced and the deleted previews when the files are 61 minutes old")
        void keepsPreviewInUse() throws Exception {
            Channel channel = newChannel();
            Channel cleared = newChannel();
            String replaced = upload(channel, ChannelImageKind.PREVIEW, ChannelImageSamples.jpeg(320, 180)).images().preview();
            String used = upload(channel, ChannelImageKind.PREVIEW, ChannelImageSamples.jpeg(320, 180)).images().preview();
            String deleted = upload(cleared, ChannelImageKind.PREVIEW, ChannelImageSamples.jpeg(320, 180)).images().preview();
            service.delete(cleared.getMemberId(), ChannelImageKind.PREVIEW);
            for (String name : List.of(replaced, used, deleted)) {
                file(name + ".jpg", Duration.ofMinutes(61));
            }

            assertThat(purger().purge()).hasValue(2);

            assertThat(storedFiles()).containsExactly(used + ".jpg");
        }

        @Test
        @DisplayName("should run on only one server when two servers start at the same time")
        void runsOnOneServer() throws Exception {
            file("oldoldoldoldoldoldold1.jpg", Duration.ofMinutes(61));
            ChannelImagePurger api1 = purger();
            ChannelImagePurger api2 = purger();

            List<OptionalInt> results = atTheSameTime(List.of(api1::purge, api2::purge));

            assertThat(results).containsExactlyInAnyOrder(OptionalInt.of(1), OptionalInt.empty());
            assertThat(storedFiles()).isEmpty();
        }

        @Test
        @DisplayName("should delete nothing when the database cannot be read")
        void keepsFilesWithoutDatabase() throws Exception {
            file("oldoldoldoldoldoldold1.jpg", Duration.ofMinutes(61));
            ChannelMapper broken = mock(ChannelMapper.class);
            DataAccessResourceFailureException failure = new DataAccessResourceFailureException("db down");
            given(broken.findImageNames()).willThrow(failure);

            assertThatThrownBy(() -> new ChannelImagePurger(broken, new ChannelImageFiles(directory), redis).purge())
                    .isSameAs(failure);

            assertThat(storedFiles()).containsExactly("oldoldoldoldoldoldold1.jpg");
        }
    }

    @Nested
    @DisplayName("PUT, DELETE /api/studio/images/{kind}")
    class Access {

        private List<MockHttpServletRequestBuilder> requests(String kind) {
            return List.of(
                    put("/api/studio/images/" + kind).header(HttpHeaders.ORIGIN, "http://localhost:8000")
                            .contentType(MediaType.IMAGE_JPEG).content(ChannelImageSamples.jpeg(320, 320)),
                    delete("/api/studio/images/" + kind).header(HttpHeaders.ORIGIN, "http://localhost:8000"));
        }

        private void assertAnswer(MockHttpServletRequestBuilder request, int status, String code) throws Exception {
            mockMvc.perform(request).andExpect(status().is(status)).andExpect(jsonPath("$.code").value(code));
        }

        private MockHttpServletRequestBuilder as(long memberId, Role role, MockHttpServletRequestBuilder request) {
            return request.with(authentication(UsernamePasswordAuthenticationToken.authenticated(
                    new LoginMember(memberId, role), null, AuthorityUtils.createAuthorityList("ROLE_" + role))));
        }

        @Test
        @DisplayName("should answer 401 when not logged in")
        void anonymous() throws Exception {
            for (var request : requests("profile")) {
                assertAnswer(request, 401, "UNAUTHENTICATED");
            }
        }

        @Test
        @DisplayName("should answer 403 FORBIDDEN when a member without the streamer role calls")
        void member() throws Exception {
            long memberId = newMember(Role.MEMBER).getId();
            for (var request : requests("profile")) {
                assertAnswer(as(memberId, Role.MEMBER, request), 403, "FORBIDDEN");
            }
        }

        @Test
        @DisplayName("should answer 403 STUDIO_TERMS_NOT_AGREED when a streamer has not agreed to the terms")
        void withoutTerms() throws Exception {
            long memberId = newChannel().getMemberId();
            for (var request : requests("profile")) {
                assertAnswer(as(memberId, Role.STREAMER, request), 403, "STUDIO_TERMS_NOT_AGREED");
            }
        }

        @Test
        @DisplayName("should answer 400 INVALID_INPUT when the kind is thumbnail")
        void unknownKind() throws Exception {
            long memberId = newChannel().getMemberId();
            studioTermsService.agree(memberId, List.of(StudioTerms.values()));
            for (var request : requests("thumbnail")) {
                assertAnswer(as(memberId, Role.STREAMER, request), 400, "INVALID_INPUT");
            }
        }

        @Test
        @DisplayName("should answer 429 IMAGE_RATE_LIMITED for a preview when five profiles were uploaded within a minute")
        void sharesTheLimit() throws Exception {
            Channel channel = newChannel();
            studioTermsService.agree(channel.getMemberId(), List.of(StudioTerms.values()));
            for (int i = 0; i < 5; i++) {
                upload(channel, ChannelImageKind.PROFILE, ChannelImageSamples.jpeg(80, 80));
            }

            assertAnswer(as(channel.getMemberId(), Role.STREAMER, requests("preview").getFirst()), 429, "IMAGE_RATE_LIMITED");
        }
    }

    @Nested
    class Reads {

        private static final String NAME = "profileprofileprofile1";

        @Test
        @DisplayName("should include the profile image of the followed channel")
        void following() {
            Channel channel = newChannel();
            channelMapper.updateProfileImage(channel.getId(), NAME);
            long viewer = newMember(Role.MEMBER).getId();
            followService.follow(viewer, channel.getId());

            assertThat(followService.following(viewer, 0).items()).extracting(FollowingChannel::profileImage)
                    .containsExactly(NAME);
        }

        @Test
        @DisplayName("should read the preview image of the followed channel without swapping it with the profile image")
        void followingPreview() {
            Channel channel = newChannel();
            channelMapper.updateProfileImage(channel.getId(), NAME);
            channelMapper.updatePreviewImage(channel.getId(), "previewpreviewpreview1");
            long viewer = newMember(Role.MEMBER).getId();
            followService.follow(viewer, channel.getId());

            assertThat(followService.following(viewer, 0).items())
                    .extracting(FollowingChannel::profileImage, FollowingChannel::previewImage)
                    .containsExactly(tuple(NAME, "previewpreviewpreview1"));
        }

        @Test
        @DisplayName("should include the profile image of the found channel")
        void channelSearch() {
            Channel channel = newChannel();
            channelMapper.updateProfileImage(channel.getId(), NAME);

            assertThat(channelMapper.searchChannels(channel.getName(), 0)).extracting(ChannelSearchItem::profileImage)
                    .containsExactly(NAME);
        }

        @Test
        @DisplayName("should include the profile image of my channel or null when there is no channel or no image")
        void myInfo() {
            Channel withImage = newChannel();
            channelMapper.updateProfileImage(withImage.getId(), NAME);

            assertThat(memberService.findMe(withImage.getMemberId()).profileImage()).isEqualTo(NAME);
            assertThat(memberService.findMe(newChannel().getMemberId()).profileImage()).isNull();
            assertThat(memberService.findMe(newMember(Role.MEMBER).getId()).profileImage()).isNull();
        }
    }
}
