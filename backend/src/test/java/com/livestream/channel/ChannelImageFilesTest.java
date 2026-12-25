package com.livestream.channel;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ChannelImageFilesTest {

    @TempDir
    private Path directory;

    @Nested
    @DisplayName("ChannelImageFiles.save")
    class Save {

        @Test
        @DisplayName("should publish each image under a new 22-character name and leave no temporary file when two images are saved")
        void publishesUnderNewName() throws Exception {
            ChannelImageFiles files = new ChannelImageFiles(directory);

            String first = files.save(new byte[] {1});
            String second = files.save(new byte[] {2});

            assertThat(first).matches("[A-Za-z0-9_-]{22}").isNotEqualTo(second);
            assertThat(Files.readAllBytes(directory.resolve(first + ".jpg"))).containsExactly(1);
            assertThat(Files.readAllBytes(directory.resolve(second + ".jpg"))).containsExactly(2);
            try (var listed = Files.list(directory)) {
                assertThat(listed.map(file -> file.getFileName().toString()))
                        .containsExactlyInAnyOrder(first + ".jpg", second + ".jpg");
            }
        }
    }
}
