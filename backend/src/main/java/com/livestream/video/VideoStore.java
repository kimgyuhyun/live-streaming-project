package com.livestream.video;

import java.nio.file.Path;

interface VideoStore {
    class MissingObject extends IllegalStateException {}

    boolean configured();
    void configureCors();
    void put(String key, Path file);
    void delete(String key);
    java.util.Map<String, java.time.Instant> list();
    long size(String key);
    SignedUrl signGet(String key);
    SignedUrl signForInspection(String key);
    UploadTicket signPut(long id, String key, long bytes);
    boolean supportsConditionalPut();
    void copyVerified(String source, String destination);
}
