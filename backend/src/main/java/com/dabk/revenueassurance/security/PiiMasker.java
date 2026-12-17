package com.dabk.revenueassurance.security;

import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

/**
 * Masks buyer and sensitive account PII before exporting extracts, logging, or invoking AI services.
 */
@Component
public class PiiMasker {

    public static final String BUYER_NAME_MASKED = "[BUYER_NAME_MASKED]";
    public static final String PHONE_MASKED = "[PHONE_MASKED]";
    public static final String ADDRESS_MASKED = "[ADDRESS_MASKED]";
    public static final String EMAIL_MASKED = "[EMAIL_MASKED]";
    public static final String ACCOUNT_MASKED = "[ACCOUNT_MASKED]";
    public static final String ACCOUNT_NAME_MASKED = "[ACCOUNT_NAME_MASKED]";

    private static final Pattern EMAIL_PATTERN =
            Pattern.compile("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}");
    private static final Pattern VN_PHONE_PATTERN =
            Pattern.compile("(?<!\\d)(?:\\+84|0)[35789][0-9*xX\\-]{6,10}(?!\\d)");
    private static final Pattern PERSONAL_CK_PATTERN =
            Pattern.compile("^([A-Z][A-Z\\s]{2,45}?)\\s+CK\\b(.*)$");
    private static final Pattern LABELED_ACCOUNT_PATTERN =
            Pattern.compile("(?i)\\b(?:STK|TK|so tai khoan|account)\\s*[:#-]?\\s*\\d{8,16}\\b");
    private static final Pattern RAW_BANK_ACCOUNT_PATTERN =
            Pattern.compile("\\b\\d{10,16}\\b(?!\\s*(?:VND|vnd|đ|d)\\b)");

    private static final Set<String> KNOWN_NON_PERSONAL_COUNTERPARTIES = Set.of(
            "VIETCOMBANK", "TPBANK", "VPBANK", "TECHCOMBANK", "MB", "MBBANK", "ACB", "BIDV", "VIETINBANK",
            "AGRIBANK", "SACOMBANK", "HDBANK", "VIB", "OCB", "MSB", "SHB",
            "VNPAY", "ONEPAY", "MOMO", "ZALOPAY", "VIETQR", "BANK_TRANSFER",
            "GHN", "GHTK", "JNT", "SHOPEE", "TIKTOK", "LAZADA", "SHOPEEFOOD", "GRABFOOD", "CASH"
    );

    public Object maskField(String columnName, Object value) {
        if (value == null) {
            return null;
        }
        String text = value.toString();
        if (text.isBlank()) {
            return value;
        }

        return switch (columnName) {
            case "customer_name", "payer_name" -> BUYER_NAME_MASKED;
            case "customer_phone_masked", "customer_phone", "phone" -> PHONE_MASKED;
            case "address" -> ADDRESS_MASKED;
            case "contact_email", "email" -> EMAIL_MASKED;
            case "bank_account_no", "account_no" -> ACCOUNT_MASKED;
            case "bank_account_name", "account_name" -> ACCOUNT_NAME_MASKED;
            case "counterparty" -> maskCounterparty(text);
            case "description", "note", "memo", "symptom", "latest_note" -> maskFreeText(text);
            default -> value;
        };
    }

    public String maskCounterparty(String counterparty) {
        String trimmed = counterparty.strip();
        String upper = trimmed.toUpperCase();
        if (KNOWN_NON_PERSONAL_COUNTERPARTIES.contains(upper)
                || upper.startsWith("CONG TY")
                || upper.startsWith("CÔNG TY")
                || upper.startsWith("HO KINH DOANH")
                || upper.startsWith("HỘ KINH DOANH")
                || upper.startsWith("CUA HANG")) {
            return trimmed;
        }
        return BUYER_NAME_MASKED;
    }

    public String maskFreeText(String text) {
        String masked = text;
        Matcher ckMatcher = PERSONAL_CK_PATTERN.matcher(masked.strip());
        if (ckMatcher.matches()) {
            String prefix = ckMatcher.group(1).strip().toUpperCase();
            if (!prefix.startsWith("PAYOUT")
                    && !prefix.startsWith("TRA LAI")
                    && !prefix.startsWith("PHI DICH VU")
                    && !prefix.startsWith("BO SUNG VON")
                    && !prefix.startsWith("CHARGEBACK")) {
                masked = BUYER_NAME_MASKED + " CK" + ckMatcher.group(2);
            }
        }
        masked = EMAIL_PATTERN.matcher(masked).replaceAll(EMAIL_MASKED);
        masked = VN_PHONE_PATTERN.matcher(masked).replaceAll(PHONE_MASKED);
        masked = LABELED_ACCOUNT_PATTERN.matcher(masked).replaceAll(ACCOUNT_MASKED);
        masked = RAW_BANK_ACCOUNT_PATTERN.matcher(masked).replaceAll(ACCOUNT_MASKED);
        return masked;
    }
}
