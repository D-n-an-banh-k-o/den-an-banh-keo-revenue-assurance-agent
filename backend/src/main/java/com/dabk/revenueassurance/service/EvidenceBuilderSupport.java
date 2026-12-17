package com.dabk.revenueassurance.service;

import com.dabk.revenueassurance.domain.dto.EvidenceRecordsDto;
import com.dabk.revenueassurance.domain.model.ArSubledgerRecord;
import com.dabk.revenueassurance.domain.model.GlJournalRecord;
import com.dabk.revenueassurance.domain.model.PaymentRecord;
import com.dabk.revenueassurance.domain.model.ReconciliationCaseResult;
import com.dabk.revenueassurance.domain.model.RefundRecord;
import com.dabk.revenueassurance.domain.model.SettlementLineRecord;
import com.dabk.revenueassurance.repository.JdbcValueHelper;
import com.dabk.revenueassurance.security.PiiMasker;
import com.dabk.revenueassurance.service.ReconciliationSnapshotService.Snapshot;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.springframework.stereotype.Component;

/**
 * Shared deterministic formatter and PII-safe EvidenceRecords builder used by both
 * MerchantKpiService and OrderEvidenceService.
 */
@Component
public class EvidenceBuilderSupport {

    public static final String AS_OF_DATE_LABEL = "02/12/2026";
    private static final DateTimeFormatter VN_DATE_FMT = DateTimeFormatter.ofPattern("dd/MM/yyyy");
    private static final DateTimeFormatter VN_SHORT_DATE_FMT = DateTimeFormatter.ofPattern("dd/MM");

    private final PiiMasker piiMasker;

    public EvidenceBuilderSupport(PiiMasker piiMasker) {
        this.piiMasker = piiMasker;
    }

    public EvidenceRecordsDto buildEvidenceRecords(Snapshot snapshot, ReconciliationCaseResult c) {
        ArSubledgerRecord ar = snapshot.arByOrderId().get(c.orderId());
        String arOrderId = ar != null ? ar.orderId() : null;

        List<String> glJournalIds = snapshot.glJournalsByOrderId()
                .getOrDefault(c.orderId(), List.of())
                .stream()
                .map(GlJournalRecord::journalId)
                .filter(id -> id != null && !id.isEmpty())
                .distinct()
                .toList();

        Set<String> refundIdSet = new LinkedHashSet<>();
        for (RefundRecord r : snapshot.refundsByOrderId().getOrDefault(c.orderId(), List.of())) {
            refundIdSet.add(r.refundId());
        }
        for (String pid : c.paymentIds()) {
            for (RefundRecord r : snapshot.refundsByPaymentId().getOrDefault(pid, List.of())) {
                refundIdSet.add(r.refundId());
            }
        }

        String summary = buildEvidenceSummaryText(c, arOrderId, glJournalIds, List.copyOf(refundIdSet));
        String maskedSummary = piiMasker.maskFreeText(summary);

        return new EvidenceRecordsDto(
                c.orderId(),
                c.merchantId(),
                c.channelOrderRef(),
                c.providerCode(),
                c.methodCode(),
                c.contractId(),
                c.paymentIds(),
                c.settlementIds(),
                c.bankStatementIds(),
                c.shipmentIds(),
                List.copyOf(refundIdSet),
                arOrderId,
                glJournalIds,
                c.ticketIds(),
                true,
                PiiMasker.BUYER_NAME_MASKED,
                PiiMasker.PHONE_MASKED,
                PiiMasker.ADDRESS_MASKED,
                PiiMasker.ACCOUNT_MASKED,
                maskedSummary
        );
    }

    public List<SettlementLineRecord> resolveOrderSettlementLines(Snapshot snapshot, ReconciliationCaseResult c) {
        Set<String> seenLineIds = new LinkedHashSet<>();
        List<SettlementLineRecord> lines = new ArrayList<>();

        String cleanChannelRef = JdbcValueHelper.strip(c.channelOrderRef());
        if (cleanChannelRef != null) {
            String refKey = c.merchantId() + "::" + cleanChannelRef;
            for (SettlementLineRecord sl : snapshot.settlementLinesByOrderChannelRef().getOrDefault(refKey, List.of())) {
                if (seenLineIds.add(sl.lineId())) {
                    lines.add(sl);
                }
            }
        }
        for (String pid : c.paymentIds()) {
            PaymentRecord p = snapshot.paymentsById().get(pid);
            if (p != null) {
                String cleanTxnId = JdbcValueHelper.strip(p.providerTxnId());
                if (cleanTxnId != null) {
                    String txnKey = c.merchantId() + "::" + cleanTxnId;
                    for (SettlementLineRecord sl : snapshot.settlementLinesByProviderTxnId()
                            .getOrDefault(txnKey, List.of())) {
                        if (seenLineIds.add(sl.lineId())) {
                            lines.add(sl);
                        }
                    }
                }
            }
        }
        return lines;
    }

    public String formatVnd(long amountVnd) {
        return formatVnd(amountVnd, false);
    }

    public String formatVnd(long amountVnd, boolean showPlus) {
        DecimalFormatSymbols symbols = new DecimalFormatSymbols(Locale.GERMAN);
        symbols.setGroupingSeparator('.');
        DecimalFormat df = new DecimalFormat("#,##0", symbols);
        String formatted = df.format(Math.abs(amountVnd)) + "đ";
        if (amountVnd < 0) {
            return "-" + formatted;
        }
        if (showPlus && amountVnd > 0) {
            return "+" + formatted;
        }
        return formatted;
    }

    public String formatDate(LocalDate date) {
        return date == null ? null : date.format(VN_DATE_FMT);
    }

    public String formatShortDate(LocalDate date) {
        return date == null ? null : date.format(VN_SHORT_DATE_FMT);
    }

    public double round2(double value) {
        return Math.round(value * 100.0) / 100.0;
    }

    public String maskText(String text) {
        if (text == null || text.isBlank()) {
            return text;
        }
        return piiMasker.maskFreeText(text);
    }

    private String buildEvidenceSummaryText(
            ReconciliationCaseResult c,
            String arOrderId,
            List<String> glJournalIds,
            List<String> refundIds) {
        List<String> parts = new ArrayList<>();
        parts.add(c.orderId());
        if (!c.paymentIds().isEmpty()) {
            parts.add(String.join(", ", c.paymentIds()));
        }
        if (!c.shipmentIds().isEmpty()) {
            parts.add(String.join(", ", c.shipmentIds()));
        }
        if (!refundIds.isEmpty()) {
            parts.add(String.join(", ", refundIds));
        }
        if (!c.settlementIds().isEmpty()) {
            parts.add(String.join(", ", c.settlementIds()));
        }
        if (!c.bankStatementIds().isEmpty()) {
            parts.add(String.join(", ", c.bankStatementIds()));
        }
        if (!glJournalIds.isEmpty()) {
            parts.add(String.join(", ", glJournalIds));
        } else if (arOrderId != null) {
            parts.add("AR-" + arOrderId);
        }
        if (!c.ticketIds().isEmpty()) {
            parts.add(String.join(", ", c.ticketIds()));
        }
        return String.join(" • ", parts);
    }
}
