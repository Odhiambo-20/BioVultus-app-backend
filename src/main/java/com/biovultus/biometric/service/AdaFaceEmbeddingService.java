package com.biovultus.biometric.service;

import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtSession;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.awt.geom.AffineTransform;
import java.io.ByteArrayInputStream;
import java.nio.FloatBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.io.ByteArrayOutputStream;
import java.util.Arrays;
import java.util.Map;
import org.apache.commons.math3.linear.Array2DRowRealMatrix;
import org.apache.commons.math3.linear.SingularValueDecomposition;
import jakarta.annotation.PreDestroy;
import javax.imageio.ImageIO;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

@Service
public class AdaFaceEmbeddingService {
    private static final int SIZE = 112;
    private static final int DIMENSIONS = 512;
    private final OrtEnvironment environment = OrtEnvironment.getEnvironment();
    private final Path modelPath;
    private OrtSession session;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public AdaFaceEmbeddingService(
            @Value("${biovultus.biometric.adaface-model:/opt/biovultus/models/adaface_ir_101.onnx}") String model
    ) {
        this.modelPath = Path.of(model).toAbsolutePath().normalize();
    }

    public synchronized float[] embed(MultipartFile file) throws Exception {
        return embed(file, null);
    }

    public synchronized float[] embed(MultipartFile file, String landmarksJson) throws Exception {
        if (file == null || file.isEmpty()) throw new IllegalArgumentException("Face image is required");
        BufferedImage source = ImageIO.read(new ByteArrayInputStream(file.getBytes()));
        if (source == null) throw new IllegalArgumentException("Unsupported face image");
        BufferedImage aligned = landmarksJson == null || landmarksJson.isBlank()
                ? resize(source)
                : align(source, objectMapper.readTree(landmarksJson));
        return embed(aligned);
    }

    public synchronized byte[] alignedJpeg(MultipartFile file, String landmarksJson) throws Exception {
        BufferedImage source = ImageIO.read(new ByteArrayInputStream(file.getBytes()));
        if (source == null) throw new IllegalArgumentException("Unsupported face image");
        BufferedImage aligned = align(source, objectMapper.readTree(landmarksJson));
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        ImageIO.write(aligned, "jpg", output);
        return output.toByteArray();
    }

    private BufferedImage align(BufferedImage source, JsonNode points) {
        double[][] src = new double[5][2];
        String[] names = {"leftEye", "rightEye", "nose", "leftMouth", "rightMouth"};
        for (int i = 0; i < names.length; i++) {
            JsonNode p = points.path(names[i]);
            src[i][0] = p.get(0).asDouble();
            src[i][1] = p.get(1).asDouble();
        }
        double[][] dst = {
                {38.2946, 51.6963}, {73.5318, 51.6963},
                {56.0252, 71.7366}, {41.5493, 92.3655},
                {70.7299, 92.3655}
        };
        double[] transform = umeyama(src, dst);
        BufferedImage out = new BufferedImage(SIZE, SIZE, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = out.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        g.drawImage(source, new AffineTransform(
                transform[0], transform[1], transform[2],
                transform[3], transform[4], transform[5]), null);
        g.dispose();
        return out;
    }

    /** Returns the 2x3 Umeyama similarity transform: destination = s*R*source + t. */
    private double[] umeyama(double[][] src, double[][] dst) {
        final int n = src.length;
        double[] srcMean = mean(src), dstMean = mean(dst);
        double[][] covariance = new double[2][2];
        double variance = 0;
        for (int i = 0; i < n; i++) {
            double sx = src[i][0] - srcMean[0], sy = src[i][1] - srcMean[1];
            double dx = dst[i][0] - dstMean[0], dy = dst[i][1] - dstMean[1];
            covariance[0][0] += dx * sx; covariance[0][1] += dx * sy;
            covariance[1][0] += dy * sx; covariance[1][1] += dy * sy;
            variance += sx * sx + sy * sy;
        }
        variance /= n;
        if (variance < 1e-10) throw new IllegalArgumentException("Degenerate face landmarks");

        SingularValueDecomposition svd = new SingularValueDecomposition(
                new Array2DRowRealMatrix(covariance, false));
        double[][] u = svd.getU().getData();
        double[][] vt = svd.getVT().getData();
        double sign = determinant(u) * determinant(vt) < 0 ? -1.0 : 1.0;
        double[][] rotation = new double[2][2];
        rotation[0][0] = u[0][0] * vt[0][0] + u[0][1] * sign * vt[1][0];
        rotation[0][1] = u[0][0] * vt[0][1] + u[0][1] * sign * vt[1][1];
        rotation[1][0] = u[1][0] * vt[0][0] + u[1][1] * sign * vt[1][0];
        rotation[1][1] = u[1][0] * vt[0][1] + u[1][1] * sign * vt[1][1];
        double[] singular = svd.getSingularValues();
        double scale = (singular[0] + sign * singular[1]) / variance;
        double tx = dstMean[0] - scale * (rotation[0][0] * srcMean[0] + rotation[0][1] * srcMean[1]);
        double ty = dstMean[1] - scale * (rotation[1][0] * srcMean[0] + rotation[1][1] * srcMean[1]);
        return new double[] {scale * rotation[0][0], scale * rotation[1][0],
                scale * rotation[0][1], scale * rotation[1][1], tx, ty};
    }

    private double[] mean(double[][] points) {
        double[] result = new double[2];
        for (double[] point : points) { result[0] += point[0]; result[1] += point[1]; }
        return new double[] {result[0] / points.length, result[1] / points.length};
    }

    private double determinant(double[][] matrix) {
        return matrix[0][0] * matrix[1][1] - matrix[0][1] * matrix[1][0];
    }

    private float[] embed(BufferedImage image) throws Exception {
        if (session == null) {
            if (!Files.isRegularFile(modelPath)) throw new IllegalStateException("AdaFace model is unavailable: " + modelPath);
            session = environment.createSession(modelPath.toString(), new OrtSession.SessionOptions());
        }
        int plane = SIZE * SIZE;
        float[] input = new float[3 * plane];
        for (int y = 0; y < SIZE; y++) for (int x = 0; x < SIZE; x++) {
            int rgb = image.getRGB(x, y), i = y * SIZE + x;
            input[i] = (((rgb) & 0xff) / 127.5f) - 1f;             // B
            input[plane + i] = ((((rgb >> 8) & 0xff) / 127.5f) - 1f); // G
            input[2 * plane + i] = ((((rgb >> 16) & 0xff) / 127.5f) - 1f); // R
        }
        String inputName = session.getInputNames().iterator().next();
        try (OnnxTensor tensor = OnnxTensor.createTensor(environment, FloatBuffer.wrap(input), new long[]{1, 3, SIZE, SIZE});
             OrtSession.Result result = session.run(Map.of(inputName, tensor))) {
            Object value = result.get(0).getValue();
            if (!(value instanceof float[][] output) || output.length != 1 || output[0].length != DIMENSIONS) {
                throw new IllegalStateException("Unexpected AdaFace output");
            }
            return l2Normalize(output[0]);
        }
    }

    private BufferedImage resize(BufferedImage source) {
        BufferedImage target = new BufferedImage(SIZE, SIZE, BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = target.createGraphics();
        graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        graphics.drawImage(source, 0, 0, SIZE, SIZE, null);
        graphics.dispose();
        return target;
    }

    private float[] l2Normalize(float[] values) {
        double sum = 0;
        for (float value : values) sum += value * value;
        double norm = Math.sqrt(sum);
        if (norm < 1e-10) throw new IllegalStateException("Invalid AdaFace output");
        float[] normalized = values.clone();
        for (int i = 0; i < normalized.length; i++) normalized[i] /= (float) norm;
        return normalized;
    }

    @PreDestroy
    public synchronized void close() throws Exception {
        if (session != null) session.close();
    }
}
