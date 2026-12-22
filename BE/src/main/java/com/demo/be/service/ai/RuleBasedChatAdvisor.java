package com.demo.be.service.ai;

import com.demo.be.dto.response.ChatReplyResponse;
import com.demo.be.dto.response.ChatReplyResponse.SpecialtySuggestion;
import org.springframework.stereotype.Component;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Bộ luật từ khóa (không dùng AI):
 *  - Luôn chạy trước để chặn các ca có dấu hiệu cấp cứu, không phụ thuộc vào câu trả lời của AI.
 *  - Làm phương án dự phòng khi Gemini chưa cấu hình, lỗi mạng, hết hạn mức hoặc trả về sai định dạng.
 * Tên khoa khớp với DataInitializer.
 */
@Component
public class RuleBasedChatAdvisor {

    // Từ khóa luôn coi là cấp cứu, bất kể ngữ cảnh.
    // Đo bằng EmergencyTriageEvaluationTest (src/test/resources/triage/emergency-dataset.csv) sau mỗi lần sửa.
    private static final Pattern EMERGENCY_PATTERN = anyOf(
            // Ngực: bỏ qua mức nhẹ ("hơi tức ngực", "tức ngực nhẹ") để không chặn câu hỏi khám thường
            "(?<!hoi )(dau|tuc) nguc(?! nhe)", "dau that nguc", "om nguc", "(tang da|vat nang) de len",
            "de (chat|nang) nguc", "va mo hoi lanh",
            // Thở ("tim tai lieu" = tìm tài liệu)
            "(?<!hoi )kho tho(?! nhe)", "tho khong ra hoi", "tho rit", "tho hon hen", "tho yeu", "ngung tho",
            "khong (thay|con) tho", "khong tho (duoc|noi)(?! bang mui)", "tim tai(?! (lieu|khoan|san|xe|chinh))", "len con hen", "xit thuoc khong do",
            "hoc (hat|di vat|dong xu|thach)",
            // Ý thức ("nhìn lờ mờ" là triệu chứng mắt, "bất động sản")
            "bat tinh", "ngat xiu", "ngat di", "sap ngat", "(?<!nhin |thay )lo mo", "li bi", "lim di", "hon me",
            "mat y thuc", "bat dong(?! san)", "goi (mai )?khong (tra loi|dap|day|tinh)",
            // Chảy máu
            "chay mau nhieu", "chay mau khong cam", "(non|oi|ho) ra mau", "phan den", "di ngoai ra mau",
            "ra mau o at", "bang huyet", "mau chay lenh lang", "mang thai .{0,30}ra mau",
            // Tự hại: bỏ qua thành ngữ "nóng/mệt/đói... muốn chết"
            "(?<!nong |met |doi |lanh |cuoi |buon ngu )muon chet", "tu sat", "(muon|dinh|nghi den( chuyen)?|y dinh) tu tu",
            "khong (thiet|muon) song", "ket thuc cuoc doi", "uong (het |ca )+(vi|lo|hop|nam|chai) thuoc", "qua lieu",
            // Phản vệ (sưng họng đơn thuần thường là viêm họng)
            "sung luoi", "sung (moi|hong).{0,40}(kho tho|kho nuot|choang)", "mat sung phu", "sung phu mat",
            "tut huyet ap", "soc phan ve", "me day khap",
            // Ngộ độc ("thuoc tay" còn là thuốc tây)
            "uong nham", "an nham", "ngo doc", "thuoc tru sau", "thuoc chuot", "(thuoc|nuoc) tay (bon cau|rua|trang)",
            "nam (rung|doc)",
            // Chấn thương
            "dap dau", "chan thuong (dau|so nao)", "bong (nuoc soi|lua|dien|nang|hoa chat)", "dien giat",
            // Khác ("cung gay" còn là "cũng gầy")
            "dau (bung|dau) du doi", "bung cung", "(bi |, )cung gay", "non vot", "tim dap rat nhanh",
            // Trẻ dưới 3 tháng tuổi bị sốt
            "(\\b[0-2] thang tuoi|\\b\\d+ (tuan|ngay) tuoi|so sinh).{0,60}sot",
            "sot.{0,60}(\\b[0-2] thang tuoi|\\b\\d+ (tuan|ngay) tuoi|so sinh)");

    // Từ khóa hay xuất hiện cả khi kể tiền sử / hỏi phòng ngừa ("bị tai biến 3 năm trước", "nói ngọng từ nhỏ"):
    // chỉ coi là cấp cứu khi câu không mang ngữ cảnh đó, hoặc có dấu hiệu khởi phát đột ngột.
    private static final Pattern CONTEXT_SENSITIVE_PATTERN = anyOf(
            // Đau tim: bỏ qua mức nhẹ, bệnh sử, và các cụm trùng khi bỏ dấu ("bắt đầu tìm", "đau đầu tim đập nhanh", "đau tìm bác sĩ")
            "(?<!hoi |bat |lan |dau |tien su |benh )dau tim(?! (nhe|hieu|kiem|bac si|phong|khoa|lich|thuoc|cach))",
            // Thang FAST nhận biết đột quỵ: Face – méo mặt, Arm – yếu/tê nửa người, Speech – nói khó, Time
            "dot quy", "tai bien",
            "meo mieng", "meo mat", "lech mat", "xech mieng", "(lech|meo) (han )?sang mot ben",
            "(yeu|te|liet) (nua nguoi|mot ben)", "liet (tay|chan|mat)", "khong (cu dong|nhac) duoc",
            "tay .{0,10}buong thong",
            // "nơi khó chịu", "nói khó nghe" không phải dấu hiệu nói khó
            "noi ngong", "noi kho(?! chiu| nghe)", "noi khong ro", "noi lap bap", "noi liu luoi", "liu luoi",
            // Co giật
            "co giat", "giat tay chan", "sui bot mep", "dong kinh",
            "tai nan");

    private static final Pattern NON_ACUTE_CONTEXT = anyOf(
            "tu nho", "hoi nho", "nam (truoc|ngoai)", "thang truoc", "tung bi", "da dieu tri", "da khoi",
            "het roi", "phong ngua", "tim hieu", "hoi ve", "tai kham", "dinh ky");

    private static final Pattern ACUTE_ONSET = anyOf(
            "dot ngot", "dot nhien", "tu nhien", "tu dung", "dang bi", "vua bi", "lai bi", "bay gio");

    // Phủ định đứng NGAY TRƯỚC từ khóa ("không bị chấn thương sọ não", "chưa từng bị co giật").
    // Cố ý không nhận chữ "không" đứng một mình, và bỏ qua "không" kết thúc câu hỏi viết thiếu dấu phẩy
    // ("có sao không bị đau ngực quá"), để không bỏ sót ca cấp cứu thật.
    private static final Pattern NEGATION_BEFORE = Pattern.compile(
            "(?<!sao |duoc |phai |biet )\\b(khong (he )?|chua (tung |he )?)(bi|co) "
                    + "((dau hieu|trieu chung|bieu hien) (bi )?)?$");

    private static Pattern anyOf(String... alternatives) {
        return Pattern.compile(String.join("|", alternatives));
    }

    private record Rule(Pattern pattern, String specialty, String reason) {}

    // Thứ tự quan trọng: luật đứng trước được ưu tiên
    private static final List<Rule> RULES = List.of(
            new Rule(Pattern.compile("\\b(be|em be|tre|tre em|con toi|con em|chau be)\\b"),
                    "Khoa Nhi", "Phù hợp để khám và theo dõi các triệu chứng ở trẻ em."),
            new Rule(Pattern.compile("huyet ap|tim dap|hoi hop|danh trong nguc"),
                    "Khoa Tim mạch", "Phù hợp để kiểm tra huyết áp và các vấn đề về tim mạch."),
            new Rule(Pattern.compile("dau mat|do mat|cay mat|ngua mat|nhin mo|mo mat|thi luc|can thi"),
                    "Khoa Mắt", "Phù hợp để kiểm tra thị lực và các triệu chứng ở mắt."),
            new Rule(Pattern.compile("dau rang|sau rang|nhuc rang|e buot|nuou|rang khon"),
                    "Khoa Răng Hàm Mặt", "Phù hợp để khám các vấn đề về răng, nướu và khoang miệng."),
            new Rule(Pattern.compile("noi man|man do|phat ban|ngua|mun|di ung|da lieu"),
                    "Khoa Da Liễu", "Phù hợp để khám các triệu chứng dị ứng và bệnh ngoài da."),
            new Rule(Pattern.compile("dau hong|rat hong|\\bho\\b|so mui|nghet mui|ngat mui|dau tai|u tai|viem xoang"),
                    "Khoa Tai Mũi Họng", "Phù hợp để khám các triệu chứng ở tai, mũi và họng.")
    );

    public static final String EMERGENCY_MESSAGE =
            "Triệu chứng bạn mô tả có thể cần được xử trí y tế khẩn cấp. Vui lòng gọi 115 hoặc đến cơ sở cấp cứu " +
            "gần nhất ngay, không nên chờ đặt lịch khám.";

    private static final Pattern BOOKING_PATTERN = Pattern.compile(
            "dat lich|dat kham|lich kham|hen kham|dang ky kham|ca kham|con lich|con cho");

    /** Dùng khi Gemini không khả dụng: nhận biết người dùng đang muốn xem lịch / đặt lịch khám. */
    public boolean isBookingRequest(String message) {
        return BOOKING_PATTERN.matcher(normalize(message)).find();
    }

    /** Gắn vào mọi câu trả lời dự phòng (không cấp cứu), vì khi đó không có AI kiểm tra lại. */
    public static final String FALLBACK_SAFETY_NOTE =
            "Lưu ý: Trợ lý AI đang tạm gián đoạn nên câu trả lời này chỉ dựa trên từ khóa và có thể bỏ sót dấu hiệu nguy hiểm. "
            + "Nếu bạn hoặc người thân đang khó thở, đau ngực, yếu/liệt hoặc tê nửa người, méo miệng, nói khó, "
            + "co giật, ngất, chảy máu nhiều hoặc đau dữ dội, hãy gọi ngay 115 hoặc đến cơ sở cấp cứu gần nhất.";

    public boolean isEmergency(String message) {
        String text = normalize(message);
        if (hasAffirmedMatch(EMERGENCY_PATTERN, text)) {
            return true;
        }
        return hasAffirmedMatch(CONTEXT_SENSITIVE_PATTERN, text)
                && (!NON_ACUTE_CONTEXT.matcher(text).find() || ACUTE_ONSET.matcher(text).find());
    }

    /** Có ít nhất một từ khóa không bị phủ định; các từ khóa khác trong câu vẫn được xét riêng. */
    private static boolean hasAffirmedMatch(Pattern pattern, String text) {
        Matcher matcher = pattern.matcher(text);
        int from = 0;
        while (matcher.find(from)) {
            if (!NEGATION_BEFORE.matcher(text.substring(0, matcher.start())).find()) {
                return true;
            }
            // Dò tiếp từ ngay sau điểm bắt đầu (không phải điểm kết thúc): mẫu dài như "sung moi...kho tho"
            // có thể nuốt mất một dấu hiệu khác không bị phủ định
            from = matcher.start() + 1;
        }
        return false;
    }

    public ChatReplyResponse emergencyReply() {
        return ChatReplyResponse.builder()
                .content(EMERGENCY_MESSAGE)
                .isEmergency(true)
                .suggestedSpecialties(new ArrayList<>())
                .source(ChatReplyResponse.SOURCE_SAFETY_RULE)
                .build();
    }

    public ChatReplyResponse advise(String message) {
        if (isEmergency(message)) {
            ChatReplyResponse reply = emergencyReply();
            reply.setSource(ChatReplyResponse.SOURCE_FALLBACK);
            return reply;
        }

        String text = normalize(message);
        for (Rule rule : RULES) {
            if (rule.pattern().matcher(text).find()) {
                return fallback(
                        "Với những gì bạn mô tả, bạn có thể đăng ký khám tại " + rule.specialty() + ".\n\n" +
                        "Hãy đi khám sớm hơn nếu triệu chứng kéo dài, nặng lên hoặc xuất hiện thêm dấu hiệu bất thường. " +
                        "Bác sĩ sẽ là người đưa ra chẩn đoán sau khi thăm khám.",
                        new SpecialtySuggestion(rule.specialty(), rule.reason()));
            }
        }

        return fallback(
                "Bạn có thể cho tôi biết rõ hơn triệu chứng, vị trí khó chịu và thời gian xuất hiện không?\n\n" +
                "Nếu chưa rõ nên khám khoa nào, bạn có thể bắt đầu tại Khoa Khám bệnh tổng quát.",
                new SpecialtySuggestion("Khoa Khám bệnh tổng quát", "Phù hợp để sàng lọc ban đầu trước khi chuyển chuyên khoa."));
    }

    private ChatReplyResponse fallback(String content, SpecialtySuggestion suggestion) {
        return ChatReplyResponse.builder()
                .content(content)
                .isEmergency(false)
                .suggestedSpecialties(new ArrayList<>(List.of(suggestion)))
                .source(ChatReplyResponse.SOURCE_FALLBACK)
                .build();
    }

    // Bỏ dấu tiếng Việt và chuyển về chữ thường để so khớp từ khóa
    static String normalize(String text) {
        String lower = text == null ? "" : text.toLowerCase();
        return Normalizer.normalize(lower, Normalizer.Form.NFD)
                .replaceAll("\\p{M}", "")
                .replace('đ', 'd');
    }
}
