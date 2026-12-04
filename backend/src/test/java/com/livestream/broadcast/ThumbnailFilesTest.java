package com.livestream.broadcast;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ThumbnailFilesTest {

    @TempDir
    Path directory;

    @Nested
    @DisplayName("replace")
    class Replace {

        @Test
        @DisplayName("should keep the old JPEG readable until the complete new file is published from the same directory")
        void publishesCompletedFile() throws IOException {
            Path published = Files.writeString(directory.resolve("21.jpg"), "old JPEG");

            boolean replaced = new ThumbnailFiles(directory).replace(21, temporary -> {
                assertThat(temporary.getParent()).isEqualTo(directory);
                assertThat(temporary).isNotEqualTo(published);
                write(temporary, "completed JPEG", true);
                assertThat(published).hasContent("old JPEG");
                return true;
            });

            assertThat(replaced).isTrue();
            assertThat(published).hasContent("completed JPEG");
        }

        @Test
        @DisplayName("should preserve the previous JPEG bytes when the frame writer fails after writing to the temporary file")
        void preservesPreviousBytes() throws IOException {
            byte[] previous = {-1, -40, 1, 2, -1, -39};
            Path published = Files.write(directory.resolve("21.jpg"), previous);

            boolean replaced = new ThumbnailFiles(directory).replace(21, temporary -> write(temporary, "partial", false));

            assertThat(replaced).isFalse();
            assertThat(Files.readAllBytes(published)).containsExactly(previous);
        }

        @Test
        @DisplayName("should remove the temporary file when the frame writer fails")
        void removesTemporaryFile() throws IOException {
            Files.writeString(directory.resolve("21.jpg"), "old JPEG");

            boolean replaced = new ThumbnailFiles(directory).replace(21, temporary -> write(temporary, "partial", false));

            assertThat(replaced).isFalse();
            try (var entries = Files.list(directory)) {
                assertThat(entries.map(Path::getFileName).map(Path::toString)).containsExactly("21.jpg");
            }
        }
    }

    private static boolean write(Path path, String content, boolean result) {
        try {
            Files.writeString(path, content);
            return result;
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }
}
