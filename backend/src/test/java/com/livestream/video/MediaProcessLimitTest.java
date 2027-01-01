package com.livestream.video;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.RETURNS_SELF;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockConstruction;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.ByteArrayInputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.Container.ExecResult;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.images.builder.Transferable;
import org.testcontainers.utility.MountableFile;

// api 이미지에 넣는 ffmpeg·ffprobe 실행 스크립트를 api와 같은 메모리 한도와 사용자 번호로 돌린다
class MediaProcessLimitTest {

    private static final long MEMORY = 512L * 1024 * 1024;   // compose.yml의 api mem_limit
    private static final int MANY = 20_000_000;

    // 300MB를 쥔 다른 프로세스가 있을 때 인자로 받은 명령을 돌리고, 그 프로세스가 살았는지 본다
    private static final String BESIDE_ANOTHER_PROCESS = """
            hold=$(mktemp -u); mkfifo "$hold"
            sleep 60 < "$hold" & reader=$!
            dd if=/dev/zero of="$hold" bs=300M count=1 2>/dev/null & other=$!
            held() { awk '/VmRSS/ { print $2 }' /proc/$other/status 2>/dev/null; }
            i=0
            until [ "$(held)" -ge 300000 ] 2>/dev/null; do
                i=$((i + 1)); [ $i -le 200 ] || { echo "no neighbour"; exit 1; }
                sleep 0.1
            done
            kills() { awk '$1 == "oom_kill" { print $2 }' /sys/fs/cgroup/memory.events; }
            before=$(kills)
            "$@" > /dev/null 2>&1
            status=$?
            [ -n "$(held)" ] && other_state=alive || other_state=dead
            echo "status=$status killed=$(($(kills) - before)) other=$other_state"
            kill $other $reader 2>/dev/null; rm -f "$hold"
            """;

    // 입력을 기다리는 동안 실행 파일, 죽는 우선순위, 데이터 상한을 읽는다
    private static final String WHILE_RUNNING = """
            input=$(mktemp -u); mkfifo "$input"
            "$1" -i "$input" > /dev/null 2>&1 & media=$!
            i=0
            until [ "$(readlink /proc/$media/exe)" = "/usr/bin/$1" ] || [ $i -ge 100 ]; do
                i=$((i + 1)); sleep 0.1
            done
            limit=$(awk '/Max data size/ { print $4 }' /proc/$media/limits)
            echo "exe=$(readlink /proc/$media/exe) priority=$(cat /proc/$media/oom_score_adj)" \\
                "parent=$(cat /proc/$$/oom_score_adj) data=$limit"
            kill -9 $media; rm -f "$input"
            """;

    private static GenericContainer<?> api;

    @TempDir
    Path directory;

    @BeforeAll
    static void startContainer() throws Exception {
        api = new GenericContainer<>("bluenviron/mediamtx:1.21.4-ffmpeg")
                .withCopyToContainer(MountableFile.forHostPath("docker/ffmpeg", 0755), "/usr/local/bin/ffmpeg")
                .withCopyToContainer(MountableFile.forHostPath("docker/ffprobe", 0755), "/usr/local/bin/ffprobe")
                .withCreateContainerCmdModifier(command -> {
                    command.withEntrypoint("sleep", "infinity").withUser("10001:10001");
                    command.getHostConfig().withMemory(MEMORY).withMemorySwap(MEMORY).withInit(true);
                });
        api.start();
        encode("/tmp/normal clip.mp4");
        encode("/tmp/4k.mp4", "-s", "3840x2160", "-t", "7", "-preset", "ultrafast", "-threads", "1");
        encode("/tmp/fragments.mp4", "-movflags", "frag_keyframe+empty_moov+default_base_moof");

        byte[] table = read("/tmp/normal clip.mp4");
        ByteBuffer.wrap(table)
                .putInt(box(table, "stsz") + 4, 1).putInt(box(table, "stsz") + 8, MANY)
                .putInt(box(table, "stts") + 8, MANY).putInt(box(table, "stts") + 12, 1)
                .putInt(box(table, "stsc") + 12, MANY);
        api.copyFileToContainer(Transferable.of(table), "/tmp/heavy-table.mp4");
        byte[] fragment = read("/tmp/fragments.mp4");
        ByteBuffer.wrap(fragment).putInt(box(fragment, "trun"), 1).putInt(box(fragment, "trun") + 4, MANY);
        // ffprobe 8은 파일 크기보다 큰 표본 수를 읽지 않아 뒤를 빈 바이트로 늘린다
        api.copyFileToContainer(Transferable.of(Arrays.copyOf(fragment, MANY)), "/tmp/heavy-fragment.mp4");
    }

    @AfterAll
    static void stopContainer() {
        api.stop();
    }

    private static void encode(String output, String... options) throws Exception {
        String[] source = {"/usr/bin/ffmpeg", "-loglevel", "error", "-nostdin", "-f", "lavfi",
                "-i", "testsrc2=size=320x180:rate=10", "-t", "1", "-c:v", "libx264", "-pix_fmt", "yuv420p"};
        ExecResult result = api.execInContainer(Stream.of(source, options, new String[] {output})
                .flatMap(Arrays::stream).toArray(String[]::new));
        assertThat(result.getExitCode()).as(result.getStderr()).isZero();
    }

    private static byte[] read(String path) {
        return api.copyFileFromContainer(path, input -> input.readAllBytes());
    }

    private static int box(byte[] mp4, String type) {
        int at = new String(mp4, StandardCharsets.ISO_8859_1).indexOf(type);
        assertThat(at).as(type).isPositive();
        return at + 4;
    }

    private static String shell(String script, String... arguments) throws Exception {
        String[] shell = {"sh", "-c", script, "sh"};
        ExecResult result = api.execInContainer(Stream.of(shell, arguments)
                .flatMap(Arrays::stream).toArray(String[]::new));
        return result.getStdout().trim();
    }

    private static String probeBesideAnotherProcess(String file) throws Exception {
        return shell(BESIDE_ANOTHER_PROCESS, "ffprobe", "-v", "error", "-show_error",
                "-show_entries", "format=duration", "-i", file);
    }

    private static String frameBesideAnotherProcess(String file) throws Exception {
        return shell(BESIDE_ANOTHER_PROCESS, "ffmpeg", "-nostdin", "-loglevel", "error", "-y", "-i", file,
                "-frames:v", "1", "/tmp/heavy.jpg");
    }

    // 프로그램은 띄우지 않고 앱이 만든 ffmpeg 명령만 받는다. 길이를 묻는 ffprobe에는 60초로 답한다
    private static List<String> ffmpegCommand(Runnable work) {
        var commands = new ArrayList<List<String>>();
        try (var builders = mockConstruction(ProcessBuilder.class, withSettings().defaultAnswer(RETURNS_SELF),
                (builder, context) -> {
                    Object words = context.arguments().getFirst();
                    commands.add((words instanceof String[] array ? Stream.of(array) : ((List<?>) words).stream())
                            .map(String::valueOf).toList());
                    Process process = mock(Process.class);
                    when(process.waitFor(anyLong(), any())).thenReturn(true);
                    when(process.getInputStream()).thenReturn(new ByteArrayInputStream("60".getBytes()));
                    when(builder.start()).thenReturn(process);
                })) {
            work.run();
        }
        commands.removeIf(command -> !command.getFirst().equals("ffmpeg"));
        assertThat(commands).hasSize(1);
        return commands.getFirst();
    }

    private VideoConfiguration.Settings settings() {
        return new VideoConfiguration.Settings(null, null, null, null, null,
                directory.resolve("recordings"), directory.resolve("images"));
    }

    private List<String> uploadCoverCommand(String url) {
        var inspection = new Mp4Inspection(new ObjectMapper(), settings());
        return ffmpegCommand(() -> inspection.thumbnail(url, "videos/upload.mp4", 60));
    }

    private List<String> replayCoverCommand(Path recording) throws Exception {
        Files.createDirectories(recording.getParent());
        Files.createFile(recording);
        var claim = new Claim(1, "token", Instant.EPOCH);
        var mapper = mock(VideoMapper.class);
        when(mapper.job(claim)).thenReturn(Optional.of(new VideoMapper.Job(1, 2L, "videos/replay.mp4", 0, null,
                false, 0, Instant.EPOCH, Instant.EPOCH, Instant.EPOCH, null)));
        var processor = new ReplayProcessor(mapper, mock(VideoStore.class), settings(),
                mock(TransactionTemplate.class), Clock.systemUTC(), mock(VideoQuotaService.class),
                mock(ChatArchive.class));
        return ffmpegCommand(() -> processor.process(claim));
    }

    @Nested
    @DisplayName("ffprobe")
    class Ffprobe {

        @Test
        @DisplayName("should stop at its own limit when a sample table needs a lot of memory")
        void limitsSampleTable() throws Exception {
            assertThat(probeBesideAnotherProcess("/tmp/heavy-table.mp4")).endsWith("killed=0 other=alive");
        }

        @Test
        @DisplayName("should stop at its own limit when a fragment needs a lot of memory")
        void limitsFragment() throws Exception {
            assertThat(probeBesideAnotherProcess("/tmp/heavy-fragment.mp4"))
                    .isEqualTo("status=1 killed=0 other=alive");
        }

        @Test
        @DisplayName("should print what the original program prints when the file is normal")
        void readsNormalFile() throws Exception {
            String[] arguments = {"-v", "error", "-show_entries", "format=duration:stream=codec_name", "-of", "json",
                    "-i", "/tmp/normal clip.mp4"};

            ExecResult result = api.execInContainer(Stream.concat(Stream.of("ffprobe"), Stream.of(arguments))
                    .toArray(String[]::new));
            ExecResult original = api.execInContainer(Stream.concat(Stream.of("/usr/bin/ffprobe"),
                    Stream.of(arguments)).toArray(String[]::new));

            assertThat(result).isEqualTo(original);
            assertThat(result.getStdout()).contains("\"h264\"", "\"1.000000\"");
        }

        @Test
        @DisplayName("should pass the exit value and the error through when the file is missing")
        void passesFailure() throws Exception {
            ExecResult result = api.execInContainer("ffprobe", "-v", "error", "-i", "/tmp/missing file.mp4");

            assertThat(result.getExitCode()).isEqualTo(1);
            assertThat(result.getStderr()).contains("/tmp/missing file.mp4: No such file or directory");
        }

        @Test
        @DisplayName("should raise the kill priority of the program only when it starts")
        void raisesPriority() throws Exception {
            assertThat(shell(WHILE_RUNNING, "ffprobe")).startsWith("exe=/usr/bin/ffprobe priority=1000 parent=0");
        }
    }

    @Nested
    @DisplayName("ffmpeg")
    class Ffmpeg {

        @Test
        @DisplayName("should be killed before the other process when a sample table needs a lot of memory")
        void killedBeforeOtherOnSampleTable() throws Exception {
            assertThat(frameBesideAnotherProcess("/tmp/heavy-table.mp4"))
                    .isEqualTo("status=137 killed=1 other=alive");
        }

        @Test
        @DisplayName("should be killed before the other process when a fragment needs a lot of memory")
        void killedBeforeOtherOnFragment() throws Exception {
            assertThat(frameBesideAnotherProcess("/tmp/heavy-fragment.mp4"))
                    .isEqualTo("status=137 killed=1 other=alive");
        }

        @Test
        @DisplayName("should raise the kill priority of the program only and leave its data size unlimited when it starts")
        void raisesPriorityWithoutLimit() throws Exception {
            assertThat(shell(WHILE_RUNNING, "ffmpeg"))
                    .isEqualTo("exe=/usr/bin/ffmpeg priority=1000 parent=0 data=unlimited");
        }

        @Test
        @DisplayName("should make the same image as the original program when the file is normal")
        void makesNormalImage() throws Exception {
            for (String[] run : new String[][] {{"ffmpeg", "/tmp/wrapped.jpg"}, {"/usr/bin/ffmpeg", "/tmp/original.jpg"}}) {
                assertThat(api.execInContainer(run[0], "-nostdin", "-loglevel", "error", "-y", "-ss", "0.1",
                        "-i", "/tmp/normal clip.mp4", "-frames:v", "1", "-vf", "scale=640:-1", run[1])
                        .getExitCode()).isZero();
            }

            assertThat(read("/tmp/wrapped.jpg")).isNotEmpty().isEqualTo(read("/tmp/original.jpg"));
        }
    }

    @Nested
    @DisplayName("cover image")
    class CoverImage {

        private Path recording;

        @BeforeEach
        void setUp() {
            recording = directory.resolve("recordings/2/out/final.mp4");
        }

        @Test
        @DisplayName("should decode with one thread when taking the cover image of an uploaded video")
        void decodesUploadWithOneThread() {
            assertThat(uploadCoverCommand("http://store/upload.mp4"))
                    .containsSubsequence("-threads", "1", "-i", "http://store/upload.mp4");
        }

        @Test
        @DisplayName("should decode with one thread when taking the cover image of a replay")
        void decodesReplayWithOneThread() throws Exception {
            assertThat(replayCoverCommand(recording))
                    .containsSubsequence("-threads", "1", "-i", recording.toString());
        }

        @Test
        @DisplayName("should make the cover image of a normal 4K replay when another process holds 300MB")
        void makesCoverBesideAnotherProcess() throws Exception {
            var command = new ArrayList<>(replayCoverCommand(recording));
            command.set(command.indexOf(recording.toString()), "/tmp/4k.mp4");
            command.set(command.size() - 1, "/tmp/cover.jpg");

            assertThat(shell(BESIDE_ANOTHER_PROCESS, command.toArray(String[]::new)))
                    .isEqualTo("status=0 killed=0 other=alive");
            assertThat(read("/tmp/cover.jpg")).isNotEmpty();
        }
    }
}
