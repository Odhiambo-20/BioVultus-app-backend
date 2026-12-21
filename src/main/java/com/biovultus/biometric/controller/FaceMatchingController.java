package com.biovultus.biometric.controller;

import com.biovultus.biometric.dto.FaceMatchResponse;
import com.biovultus.biometric.service.FaceMatchingService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.bind.annotation.RequestParam;
import java.util.ArrayList;
import java.util.List;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

@RestController
@RequestMapping("/api/biometric")
public class FaceMatchingController {
    private final FaceMatchingService service;
    private final com.biovultus.biometric.service.AdaFaceEmbeddingService adaFace;
    private final ObjectMapper objectMapper;
    private final Path debugRoot = Path.of(System.getProperty("java.io.tmpdir"), "biovultus-debug");

    public FaceMatchingController(FaceMatchingService service, com.biovultus.biometric.service.AdaFaceEmbeddingService adaFace, ObjectMapper objectMapper) {
        this.service = service;
        this.adaFace = adaFace;
        this.objectMapper = objectMapper;
    }

    @PostMapping(value = "/face-match-image", consumes = "multipart/form-data")
    public ResponseEntity<FaceMatchResponse> matchImage(@RequestPart("image") MultipartFile image,
                                                        @RequestParam(value = "landmarks", required = false) String landmarks) throws Exception {
        return ResponseEntity.ok(service.search(adaFace.embed(image, landmarks)));
    }

    /** Matches every detected face crop in one request. The caller must send the
     * same number of `images` and `landmarks` parts; no uploaded image is stored. */
    @PostMapping(value = "/face-match-images", consumes = "multipart/form-data")
    public ResponseEntity<List<FaceMatchResponse>> matchImages(
            @RequestPart("images") List<MultipartFile> images,
            @RequestParam(value = "landmarks", required = false) String landmarksJson) throws Exception {
        if (images.isEmpty()) return ResponseEntity.badRequest().build();
        final List<String> landmarks = landmarksJson == null ? List.of()
                : objectMapper.readValue(landmarksJson, new TypeReference<List<String>>() {});
        final List<FaceMatchResponse> responses = new ArrayList<>();
        for (int i = 0; i < images.size(); i++) {
            final String faceLandmarks = landmarks != null && i < landmarks.size()
                    ? landmarks.get(i) : null;
            responses.add(service.search(adaFace.embed(images.get(i), faceLandmarks)));
        }
        return ResponseEntity.ok(responses);
    }

    @PostMapping(value = "/debug-face-pipeline", consumes = "multipart/form-data")
    public ResponseEntity<String> debugFacePipeline(
            @RequestPart("original") MultipartFile original,
            @RequestPart("crop") MultipartFile crop,
            @RequestParam("landmarks") String landmarks) throws Exception {
        String id = UUID.randomUUID().toString();
        Path folder = debugRoot.resolve(id);
        Files.createDirectories(folder);
        Files.write(folder.resolve("01-original-frame.jpg"), original.getBytes());
        Files.write(folder.resolve("02-retinaface-landmarks.jpg"), crop.getBytes());
        Files.writeString(folder.resolve("landmarks.json"), landmarks);
        Files.write(folder.resolve("03-umeyama-aligned-112x112.jpg"),
                adaFace.alignedJpeg(crop, landmarks));
        Executors.newSingleThreadScheduledExecutor().schedule(() -> {
            try (var paths = Files.walk(folder)) {
                paths.sorted(java.util.Comparator.reverseOrder()).forEach(path -> {
                    try { Files.deleteIfExists(path); } catch (Exception ignored) { }
                });
            } catch (Exception ignored) { }
        }, 30, TimeUnit.MINUTES);
        return ResponseEntity.ok(folder.toString());
    }
}
