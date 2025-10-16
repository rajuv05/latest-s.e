package com.example.attendancesystem.service;

import ai.onnxruntime.*;
import com.example.attendancesystem.dto.FaceResult;
import org.bytedeco.javacpp.FloatPointer;
import org.bytedeco.javacpp.indexer.UByteIndexer;
import org.bytedeco.opencv.global.opencv_core;
import org.bytedeco.opencv.global.opencv_dnn;
import org.bytedeco.opencv.global.opencv_imgcodecs;
import org.bytedeco.opencv.global.opencv_imgproc;
import org.bytedeco.opencv.opencv_core.*;
import org.bytedeco.opencv.opencv_dnn.Net;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.Resource;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import javax.annotation.PostConstruct;
import java.io.*;
import java.nio.*;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

@Service
public class FaceRecognitionService {

    private OrtEnvironment env;
    private OrtSession arcfaceSession;
    private String arcfaceInputName = null;
    private Net retinaNet;

    private final Map<String, float[]> registeredEmbeddings = new ConcurrentHashMap<>();
    private final Map<String, String> studentNames = new ConcurrentHashMap<>();
    private final List<Map<String, Object>> recognitionLogs = Collections.synchronizedList(new ArrayList<>());

    // Retina input size used for detector
    private static final int RETINA_INPUT_SIZE = 320;

    // ArcFace similarity threshold
    private static final double MATCH_THRESHOLD = 0.60;

    @PostConstruct
    public void loadModels() throws Exception {
        env = OrtEnvironment.getEnvironment();

        // Load ArcFace (MobileFace backbone)
        Resource arcfaceResource = new ClassPathResource("models/w600k_r50.onnx");
        File arcfaceFile = copyToTempFile(arcfaceResource, "arcface-mbf-");
        arcfaceSession = env.createSession(arcfaceFile.getAbsolutePath(), new OrtSession.SessionOptions());
        arcfaceInputName = arcfaceSession.getInputNames().iterator().next();

        // Load detection model (det_10g.onnx or SCRFD)
        Resource retinaResource = new ClassPathResource("models/retinaface-resnet50.onnx");
        File retinaFile = copyToTempFile(retinaResource, "det-");
        retinaNet = opencv_dnn.readNetFromONNX(retinaFile.getAbsolutePath());

        System.out.println("✅ Models loaded: Detector (det_10g) + ArcFace (w600k_mbf)");
    }

    private File copyToTempFile(Resource resource, String prefix) throws IOException {
        File tempFile = File.createTempFile(prefix, ".onnx");
        try (InputStream in = resource.getInputStream(); OutputStream out = new FileOutputStream(tempFile)) {
            in.transferTo(out);
        }
        tempFile.deleteOnExit();
        return tempFile;
    }

    /* ---------------- REGISTER ---------------- */
    public ResponseEntity<String> registerStudent(String rollNo, String name, List<MultipartFile> files) {
        try {
            if (files == null || files.isEmpty())
                return ResponseEntity.badRequest().body("No image files provided");

            // Create directory for cropped samples
            File saveDir = new File("uploads" + File.separator + rollNo + "_" + name);
            if (!saveDir.exists() && !saveDir.mkdirs())
                return ResponseEntity.internalServerError().body("❌ Cannot create directory: " + saveDir.getAbsolutePath());

            List<float[]> embeddings = new ArrayList<>();
            int index = 1;

            for (MultipartFile file : files) {
                // detectAndAlignFace now returns cropped-resized 112x112 Mat (or null)
                Mat cropped112 = detectAndAlignFace(file);
                if (cropped112 == null)
                    return ResponseEntity.badRequest().body("❌ No face in " + file.getOriginalFilename());

                // Save cropped face
                String outPath = saveDir.getAbsolutePath() + File.separator + "aligned_" + String.format("%02d", index++) + ".jpg";
                opencv_imgcodecs.imwrite(outPath, cropped112);

                // Generate embedding
                embeddings.add(getFaceEmbedding(cropped112));
            }

            // Average embeddings and register
            float[] avg = averageEmbeddings(embeddings);
            registeredEmbeddings.put(rollNo, avg);
            studentNames.put(rollNo, name);

            return ResponseEntity.ok("✅ Registered " + name + " (" + rollNo + "), cropped faces stored in: " + saveDir.getAbsolutePath());
        } catch (Exception e) {
            e.printStackTrace();
            return ResponseEntity.internalServerError().body("❌ Registration failed: " + e.getMessage());
        }
    }

    private float[] averageEmbeddings(List<float[]> list) {
        if (list == null || list.isEmpty()) return new float[0];
        int len = list.get(0).length;
        float[] avg = new float[len];
        for (float[] v : list) for (int i = 0; i < len; i++) avg[i] += v[i];
        for (int i = 0; i < len; i++) avg[i] /= list.size();
        return normalize(avg);
    }

    /* ---------------- RECOGNIZE SINGLE ---------------- */
    public FaceResult recognizeStudentFace(MultipartFile file, String lecture) {
        try {
            Mat croppedFace = detectAndAlignFace(file); // now cropping/resizing only
            if (croppedFace == null) {
                return new FaceResult(null, "No face detected", 0.0, "fail");
            }

            float[] emb = getFaceEmbedding(croppedFace);
            MatchResult match = findBestMatchWithScore(emb);

            if (match != null && match.similarity > MATCH_THRESHOLD) {
                String name = studentNames.get(match.rollNo);

                if (name == null) {
                    return new FaceResult(match.rollNo, "Unregistered name", match.similarity, "warning");
                }

                Map<String, Object> log = new HashMap<>();
                log.put("rollNo", match.rollNo);
                log.put("name", name);
                log.put("lecture", lecture);
                log.put("time", new Date().toString());
                log.put("accuracy", match.similarity);
                recognitionLogs.add(log);

                return new FaceResult(match.rollNo, name, match.similarity, "success");
            }

            return new FaceResult(null, "Unknown", 0.0, "unknown");

        } catch (Exception e) {
            e.printStackTrace();
            return new FaceResult(null, "Error: " + e.getMessage(), 0.0, "error");
        }
    }

    /* ---------------- FACE DETECTION + CROP (no alignment) ---------------- */
    /**
     * Runs detector, decodes boxes, chooses best box and returns a cropped 112x112 face Mat.
     * NOTE: alignment/warp removed as requested — we only crop & resize.
     */
    private Mat detectAndAlignFace(MultipartFile file) throws IOException {
        File conv = convert(file);
        Mat img = opencv_imgcodecs.imread(conv.getAbsolutePath());
        if (img == null || img.empty()) return null;

        // Prepare blob for detector
        Mat resized = new Mat();
        opencv_imgproc.resize(img, resized, new Size(RETINA_INPUT_SIZE, RETINA_INPUT_SIZE));
        Mat blob = opencv_dnn.blobFromImage(resized, 1.0, new Size(RETINA_INPUT_SIZE, RETINA_INPUT_SIZE),
                new Scalar(104, 117, 123, 0), false, false, opencv_core.CV_32F);

        retinaNet.setInput(blob);
        MatVector outs = new MatVector();
        retinaNet.forward(outs, retinaNet.getUnconnectedOutLayersNames());

        if (outs == null || outs.size() == 0) return null;

        // Expecting loc, conf, landms (landms decoded but not used for alignment)
        Mat locMat = outs.size() > 0 ? outs.get(0) : null;
        Mat confMat = outs.size() > 1 ? outs.get(1) : null;
        Mat landmMat = outs.size() > 2 ? outs.get(2) : null;
        if (locMat == null || confMat == null) return null;

        FloatPointer locPtr = new FloatPointer(locMat.data());
        FloatPointer confPtr = new FloatPointer(confMat.data());
        FloatPointer landmPtr = landmMat != null ? new FloatPointer(landmMat.data()) : null;

        List<float[]> anchors = generateAnchors(RETINA_INPUT_SIZE, RETINA_INPUT_SIZE);

        float maxScore = 0f;
        Rect bestRect = null;
        float[] bestLandmarks = null;

        int N = Math.min(anchors.size(), (int) locMat.size(1));

        for (int i = 0; i < N; i++) {
            float score = confPtr.get(i * 2 + 1);
            if (score < 0.45f) continue; // adjust detection threshold if needed

            if (score > maxScore) {
                maxScore = score;

                float dx = locPtr.get(i * 4);
                float dy = locPtr.get(i * 4 + 1);
                float dw = locPtr.get(i * 4 + 2);
                float dh = locPtr.get(i * 4 + 3);

                float[] a = anchors.get(i);
                float cx = a[0] + dx * 0.1f * a[2];
                float cy = a[1] + dy * 0.1f * a[3];
                float w = (float) (Math.exp(dw * 0.2) * a[2]);
                float h = (float) (Math.exp(dh * 0.2) * a[3]);

                int x1 = Math.max(0, Math.round((cx - w / 2f) * img.cols()));
                int y1 = Math.max(0, Math.round((cy - h / 2f) * img.rows()));
                int bw = Math.min(img.cols() - x1, Math.round(w * img.cols()));
                int bh = Math.min(img.rows() - y1, Math.round(h * img.rows()));

                bestRect = new Rect(x1, y1, bw, bh);

                // optionally decode landmarks (we keep them for debugging/optional future use)
                if (landmPtr != null) {
                    float[] lm = new float[10];
                    for (int k = 0; k < 5; k++) {
                        float lx = landmPtr.get(i * 10 + k * 2);
                        float ly = landmPtr.get(i * 10 + k * 2 + 1);
                        float lpx = a[0] + lx * 0.1f * a[2];
                        float lpy = a[1] + ly * 0.1f * a[3];
                        lm[k * 2] = lpx * img.cols();
                        lm[k * 2 + 1] = lpy * img.rows();
                    }
                    bestLandmarks = lm;
                } else {
                    bestLandmarks = null;
                }
            }
        }

        if (bestRect == null) return null;

        // Crop + resize to 112x112 (no geometric alignment)
        Mat cropped = new Mat(img, bestRect).clone();
        Mat out = new Mat();
        opencv_imgproc.resize(cropped, out, new Size(112, 112));
        return out;
    }

    /* ---------------- EMBEDDING ---------------- */
    private float[] getFaceEmbedding(Mat alignedFace) throws OrtException {
        // Ensure alignedFace is 112x112 BGR
        Mat rgb = new Mat();
        opencv_imgproc.cvtColor(alignedFace, rgb, opencv_imgproc.COLOR_BGR2RGB);

        UByteIndexer idx = rgb.createIndexer();
        float[] chw = new float[3 * 112 * 112];
        int p = 0;
        for (int c = 0; c < 3; c++)
            for (int y = 0; y < 112; y++)
                for (int x = 0; x < 112; x++)
                    chw[p++] = (idx.get(y, x, c) - 127.5f) / 127.5f;
        idx.release();

        FloatBuffer fb = ByteBuffer.allocateDirect(chw.length * 4)
                .order(ByteOrder.nativeOrder()).asFloatBuffer();
        fb.put(chw).rewind();

        try (OnnxTensor tensor = OnnxTensor.createTensor(env, fb, new long[]{1, 3, 112, 112});
             OrtSession.Result res = arcfaceSession.run(Collections.singletonMap(arcfaceInputName, tensor))) {
            Object val = res.get(0).getValue();
            float[] emb;
            if (val instanceof float[][]) {
                emb = ((float[][]) val)[0];
            } else if (val instanceof float[]) {
                emb = (float[]) val;
            } else {
                float[][] tmp = (float[][]) res.get(0).getValue();
                emb = tmp[0];
            }
            return normalize(emb);
        }
    }

    /* ---------------- MATCHING ---------------- */
    private MatchResult findBestMatchWithScore(float[] emb) {
        String best = null;
        double bestSim = -1;
        for (var e : registeredEmbeddings.entrySet()) {
            double sim = cosine(emb, e.getValue());
            if (sim > bestSim) { bestSim = sim; best = e.getKey(); }
        }
        return best != null ? new MatchResult(best, bestSim) : null;
    }

    private double cosine(float[] a, float[] b) {
        double dot = 0, na = 0, nb = 0;
        for (int i = 0; i < a.length; i++) { dot += a[i] * b[i]; na += a[i] * a[i]; nb += b[i] * b[i]; }
        return dot / (Math.sqrt(na) * Math.sqrt(nb) + 1e-6);
    }

    private float[] normalize(float[] v) {
        double norm = 0; for (float x : v) norm += x * x;
        norm = Math.sqrt(norm);
        for (int i = 0; i < v.length; i++) v[i] /= (float) (norm + 1e-6);
        return v;
    }

    /* ---------------- UTILS ---------------- */
    public File convert(MultipartFile file) throws IOException {
        File f = File.createTempFile("upload-", ".jpg");
        file.transferTo(f);
        return f;
    }

    private List<float[]> generateAnchors(int w, int h) {
        int[] steps = {8, 16, 32};
        float[][] minSizes = {{16, 32}, {64, 128}, {256, 512}};
        List<float[]> anchors = new ArrayList<>();
        for (int i = 0; i < steps.length; i++) {
            int fmW = (int) Math.ceil((float) w / steps[i]);
            int fmH = (int) Math.ceil((float) h / steps[i]);
            for (int y = 0; y < fmH; y++)
                for (int x = 0; x < fmW; x++)
                    for (float s : minSizes[i])
                        anchors.add(new float[]{
                                (x + 0.5f) * steps[i] / (float) w,
                                (y + 0.5f) * steps[i] / (float) h,
                                s / (float) w,
                                s / (float) h
                        });
        }
        return anchors;
    }

    /* ---------------- DEBUG ---------------- */
    public String testDetectOnly(MultipartFile file) throws IOException {
        Mat cropped = detectAndAlignFace(file);
        if (cropped == null) return "❌ No face detected";
        File conv = convert(file);
        String path = conv.getParent() + File.separator + "cropped_112.jpg";
        opencv_imgcodecs.imwrite(path, cropped);
        return "✅ Cropped face saved: " + path;
    }

    /* ---------------- Helper ---------------- */
    private static class MatchResult {
        String rollNo; double similarity;
        MatchResult(String r,double s){rollNo=r;similarity=s;}
    }

    /* ---------------- Logs ---------------- */
    public List<Map<String,Object>> getRecognitionLogs() {
        return recognitionLogs;
    }
}
