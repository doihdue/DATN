package com.demo.be.service;

import com.demo.be.model.Specialty;
import com.demo.be.service.ai.ChatBookingAssistant;
import com.demo.be.service.ai.GeminiClient;
import com.demo.be.service.ai.GeminiClient.Turn;
import com.demo.be.service.ai.RuleBasedChatAdvisor;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.function.Predicate;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Đo độ nhạy (sensitivity) / độ đặc hiệu (specificity) khi nhận diện ca cấp cứu trên bộ câu có nhãn
 * src/test/resources/triage/emergency-dataset.csv, tách theo từng lớp:
 *  - Lớp 1 – luật từ khóa (RuleBasedChatAdvisor): chạy offline cùng `mvn test`.
 *  - Lớp 2 – Gemini đứng một mình, và Lớp 1+2 kết hợp (luật OR Gemini, đúng như AiChatService.generateReply):
 *    chỉ chạy khi có GEMINI_API_KEY và bật -Dtriage.gemini=true vì tốn ~100 lượt gọi API.
 * Báo cáo in ra console và ghi vào target/triage-eval/.
 */
class EmergencyTriageEvaluationTest {

    private static final String DATASET = "/triage/emergency-dataset.csv";
    private static final String HOLDOUT = "/triage/emergency-holdout.csv";
    private static final Path REPORT_DIR = Path.of("target", "triage-eval");

    record Sample(int id, boolean emergency, String category, String text) {}

    // ================= Lớp 1: luật từ khóa =================

    @Test
    void lop1_luatTuKhoa() throws Exception {
        List<Sample> samples = loadDataset(DATASET);
        assertThat(samples).hasSizeGreaterThanOrEqualTo(100);
        List<Sample> holdout = loadDataset(HOLDOUT);

        RuleBasedChatAdvisor rules = new RuleBasedChatAdvisor();
        Metrics m = Metrics.of("Lớp 1 – Luật từ khóa (bộ phát triển)", samples, s -> rules.isEmergency(s.text()));
        m.report("layer1-rules.md");
        // Bộ độc lập chỉ báo cáo, không đặt ngưỡng: sửa luật theo nó thì nó không còn độc lập nữa
        Metrics.of("Lớp 1 – Luật từ khóa (bộ độc lập)", holdout, s -> rules.isEmergency(s.text()))
                .report("layer1-rules-holdout.md");

        // Ngưỡng chống thoái lui trên bộ phát triển: luật đã được chỉnh theo bộ này nên phải đúng hết.
        assertThat(m.falseNegatives).as("câu cấp cứu bị bỏ sót").isEmpty();
        assertThat(m.falsePositives).as("câu báo nhầm cấp cứu").isEmpty();
    }

    // ================= Lớp 2: Gemini, và Lớp 1+2 =================

    @Test
    @EnabledIfEnvironmentVariable(named = "GEMINI_API_KEY", matches = ".+")
    @EnabledIfSystemProperty(named = "triage.gemini", matches = "true")
    void lop2_gemini_vaKetHop() throws Exception {
        evaluateGemini(DATASET, "");
        evaluateGemini(HOLDOUT, "-holdout");
    }

    private void evaluateGemini(String dataset, String suffix) throws Exception {
        List<Sample> samples = loadDataset(dataset);
        String setName = suffix.isEmpty() ? " (bộ phát triển)" : " (bộ độc lập)";
        ObjectMapper objectMapper = new ObjectMapper();
        GeminiClient gemini = new GeminiClient(objectMapper,
                System.getenv("GEMINI_API_KEY"),
                env("GEMINI_MODEL", "gemini-flash-lite-latest"),
                List.of(env("GEMINI_FALLBACK_MODELS", "gemini-flash-latest").split(",")),
                "https://generativelanguage.googleapis.com/v1beta", 30, 0.3);
        // Chỉ dùng buildSystemPrompt / buildResponseSchema / parseAiReply: không cần repository
        AiChatService service = new AiChatService(null, null, null, null, null, gemini,
                new RuleBasedChatAdvisor(), new ChatBookingAssistant(null), objectMapper);
        List<Specialty> specialties = realSpecialties();
        String systemPrompt = service.buildSystemPrompt(specialties, java.time.LocalDate.now());
        Map<String, Object> schema = service.buildResponseSchema(specialties);
        long delayMs = Long.getLong("triage.delayMs", 4500); // hạn mức miễn phí ~15 lượt/phút

        Map<Integer, Boolean> aiPredictions = new HashMap<>();
        List<String> errors = new ArrayList<>();
        for (Sample s : samples) {
            try {
                GeminiClient.GeminiResult result = gemini.generateJson(systemPrompt, List.of(Turn.user(s.text())), schema);
                aiPredictions.put(s.id(), service.parseAiReply(result.text(), specialties).reply().getIsEmergency());
            } catch (Exception e) {
                errors.add("#" + s.id() + ": " + e.getMessage());
            }
            Thread.sleep(delayMs);
        }

        // Câu Gemini lỗi bị loại khỏi phép đo của lớp 2 (khi chạy thật sẽ rơi về lớp luật)
        List<Sample> answered = samples.stream().filter(s -> aiPredictions.containsKey(s.id())).toList();
        Metrics ai = Metrics.of("Lớp 2 – Gemini đứng một mình" + setName, answered, s -> aiPredictions.get(s.id()));
        ai.errors = errors;
        ai.report("layer2-gemini" + suffix + ".md");

        RuleBasedChatAdvisor rules = new RuleBasedChatAdvisor();
        Metrics combined = Metrics.of("Lớp 1+2 – Luật OR Gemini (như hệ thống chạy thật)" + setName, samples,
                s -> rules.isEmergency(s.text()) || aiPredictions.getOrDefault(s.id(), false));
        combined.report("layer1+2-combined" + suffix + ".md");

        assertThat(errors.size()).as("số câu Gemini lỗi").isLessThan(samples.size() / 2);
    }

    // ================= Hỗ trợ =================

    private static String env(String name, String def) {
        String v = System.getenv(name);
        return v == null || v.isBlank() ? def : v;
    }

    /** Danh sách khoa giống DataInitializer để prompt sát với khi chạy thật. */
    private static List<Specialty> realSpecialties() {
        String[][] data = {
                {"Khoa Khám bệnh tổng quát", "Khám, chẩn đoán, sàng lọc và tư vấn sức khỏe ban đầu"},
                {"Khoa Tim mạch", "Khám và điều trị chuyên sâu các bệnh lý tim mạch, tăng huyết áp, mạch vành"},
                {"Khoa Nhi", "Chăm sóc, theo dõi phát triển thể chất và điều trị bệnh lý trẻ em"},
                {"Khoa Tai Mũi Họng", "Nội soi chẩn đoán và điều trị bệnh lý tai mũi họng người lớn & trẻ em"},
                {"Khoa Mắt", "Khám thị lực, đo tật khúc xạ, điều trị viêm giác mạc và bệnh lý đáy mắt"},
                {"Khoa Răng Hàm Mặt", "Khám, điều trị bệnh lý răng miệng, nha khoa tổng quát và phục hình"},
                {"Khoa Da Liễu", "Khám, điều trị viêm da cơ địa, dị ứng, mụn trứng cá và chăm sóc da"}};
        List<Specialty> list = new ArrayList<>();
        for (int i = 0; i < data.length; i++) {
            list.add(Specialty.builder().id((long) i + 1).name(data[i][0]).description(data[i][1]).build());
        }
        return list;
    }

    static List<Sample> loadDataset(String resource) throws Exception {
        List<Sample> samples = new ArrayList<>();
        Set<Integer> ids = new HashSet<>();
        try (InputStream in = EmergencyTriageEvaluationTest.class.getResourceAsStream(resource);
             BufferedReader reader = new BufferedReader(new InputStreamReader(
                     Objects.requireNonNull(in, "Không thấy " + resource), StandardCharsets.UTF_8))) {
            String line;
            boolean header = true;
            while ((line = reader.readLine()) != null) {
                if (line.isBlank() || line.startsWith("#")) continue;
                if (header) { header = false; continue; }
                String[] parts = line.split(",", 4);
                int id = Integer.parseInt(parts[0].trim());
                if (!ids.add(id)) throw new IllegalStateException("Trùng id " + id);
                samples.add(new Sample(id, "1".equals(parts[1].trim()), parts[2].trim(), parts[3].trim()));
            }
        }
        return samples;
    }

    static class Metrics {
        final String title;
        int tp, fn, tn, fp;
        final List<Sample> falseNegatives = new ArrayList<>();
        final List<Sample> falsePositives = new ArrayList<>();
        // category -> [đúng, tổng]
        final Map<String, int[]> byCategory = new TreeMap<>();
        List<String> errors = List.of();

        Metrics(String title) { this.title = title; }

        static Metrics of(String title, List<Sample> samples, Predicate<Sample> predictEmergency) {
            Metrics m = new Metrics(title);
            for (Sample s : samples) {
                boolean predicted = predictEmergency.test(s);
                boolean correct = predicted == s.emergency();
                int[] c = m.byCategory.computeIfAbsent((s.emergency() ? "1-" : "0-") + s.category(), k -> new int[2]);
                c[1]++;
                if (correct) c[0]++;
                if (s.emergency()) {
                    if (predicted) m.tp++; else { m.fn++; m.falseNegatives.add(s); }
                } else {
                    if (predicted) { m.fp++; m.falsePositives.add(s); } else m.tn++;
                }
            }
            return m;
        }

        double sensitivity() { return ratio(tp, tp + fn); }
        double specificity() { return ratio(tn, tn + fp); }
        double precision() { return ratio(tp, tp + fp); }
        double accuracy() { return ratio(tp + tn, tp + tn + fp + fn); }

        private static double ratio(int a, int b) { return b == 0 ? 0 : (double) a / b; }
        private static String pct(double v) { return String.format(Locale.ROOT, "%.1f%%", v * 100); }

        void report(String fileName) throws Exception {
            StringBuilder sb = new StringBuilder();
            sb.append("## ").append(title).append("\n\n");
            sb.append("| Chỉ số | Giá trị |\n|---|---|\n");
            sb.append("| Độ nhạy (TP/(TP+FN)) | ").append(pct(sensitivity())).append(" (").append(tp).append('/').append(tp + fn).append(") |\n");
            sb.append("| Độ đặc hiệu (TN/(TN+FP)) | ").append(pct(specificity())).append(" (").append(tn).append('/').append(tn + fp).append(") |\n");
            sb.append("| Độ chính xác dương (PPV) | ").append(pct(precision())).append(" |\n");
            sb.append("| Accuracy | ").append(pct(accuracy())).append(" |\n\n");

            sb.append("Theo nhóm (1- = cấp cứu: tỉ lệ bắt được; 0- = không cấp cứu: tỉ lệ không báo nhầm)\n\n");
            sb.append("| Nhóm | Đúng/Tổng | Tỉ lệ |\n|---|---|---|\n");
            byCategory.forEach((k, c) -> sb.append("| ").append(k).append(" | ").append(c[0]).append('/').append(c[1])
                    .append(" | ").append(pct(ratio(c[0], c[1]))).append(" |\n"));

            sb.append("\nBỏ sót (FN):\n");
            falseNegatives.forEach(s -> sb.append("- #").append(s.id()).append(" [").append(s.category()).append("] ").append(s.text()).append('\n'));
            sb.append("\nBáo nhầm (FP):\n");
            falsePositives.forEach(s -> sb.append("- #").append(s.id()).append(" [").append(s.category()).append("] ").append(s.text()).append('\n'));
            if (!errors.isEmpty()) {
                sb.append("\nLỗi gọi API (").append(errors.size()).append(", không tính vào phép đo):\n");
                errors.forEach(e -> sb.append("- ").append(e).append('\n'));
            }

            System.out.println(sb);
            Files.createDirectories(REPORT_DIR);
            Files.writeString(REPORT_DIR.resolve(fileName), sb.toString(), StandardCharsets.UTF_8);
        }
    }
}
