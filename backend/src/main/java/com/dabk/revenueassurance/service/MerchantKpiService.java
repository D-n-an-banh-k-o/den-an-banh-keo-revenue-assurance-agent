package com.dabk.revenueassurance.service;

import com.dabk.revenueassurance.domain.dto.EvidenceRecordsDto;
import com.dabk.revenueassurance.domain.dto.MerchantDashboardResponse;
import com.dabk.revenueassurance.domain.dto.MerchantDashboardResponse.AgeingBucketsDto;
import com.dabk.revenueassurance.domain.dto.MerchantDashboardResponse.ChannelKpiDto;
import com.dabk.revenueassurance.domain.dto.MerchantDashboardResponse.DashboardKpiSummaryDto;
import com.dabk.revenueassurance.domain.dto.MerchantDashboardResponse.DashboardOrderItemDto;
import com.dabk.revenueassurance.domain.dto.MerchantDashboardResponse.MerchantOptionDto;
import com.dabk.revenueassurance.domain.dto.MerchantDashboardResponse.NonSalesItemDto;
import com.dabk.revenueassurance.domain.dto.MerchantDashboardResponse.RmRiskSignalsDto;
import com.dabk.revenueassurance.domain.dto.MerchantDashboardResponse.SalesVsNonSalesSummaryDto;
import com.dabk.revenueassurance.domain.dto.MerchantExceptionListResponse;
import com.dabk.revenueassurance.domain.dto.MerchantExceptionListResponse.ExceptionOrderItemDto;
import com.dabk.revenueassurance.domain.enums.BucketType;
import com.dabk.revenueassurance.domain.enums.PriorityTier;
import com.dabk.revenueassurance.domain.enums.RootCauseCode;
import com.dabk.revenueassurance.domain.exception.ResourceNotFoundException;
import com.dabk.revenueassurance.domain.model.BankStatementRecord;
import com.dabk.revenueassurance.domain.model.MerchantRecord;
import com.dabk.revenueassurance.domain.model.NonSalesStatementResult;
import com.dabk.revenueassurance.domain.model.OrderRecord;
import com.dabk.revenueassurance.domain.model.PeriodAdjustmentResult;
import com.dabk.revenueassurance.domain.model.ReconciliationCaseResult;
import com.dabk.revenueassurance.domain.model.SettlementLineRecord;
import com.dabk.revenueassurance.domain.model.SettlementRecord;
import com.dabk.revenueassurance.engine.SandboxCalendar;
import com.dabk.revenueassurance.repository.JdbcValueHelper;
import com.dabk.revenueassurance.security.PiiMasker;
import com.dabk.revenueassurance.service.ReconciliationSnapshotService.Snapshot;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;

/**
 * Deterministic KPI & Exception List service covering all 40 merchants (MS3-01 / Issue #27).
 */
@Service
public class MerchantKpiService {

    private final ReconciliationSnapshotService snapshotService;
    private final EvidenceBuilderSupport evidenceSupport;

    public MerchantKpiService(
            ReconciliationSnapshotService snapshotService,
            EvidenceBuilderSupport evidenceSupport) {
        this.snapshotService = snapshotService;
        this.evidenceSupport = evidenceSupport;
    }

    public MerchantDashboardResponse getDashboard(String merchantId, String viewModeParam) {
        Snapshot snapshot = snapshotService.getSnapshot();
        MerchantRecord merchant = requireMerchant(snapshot, merchantId);
        String viewMode = "owner".equalsIgnoreCase(viewModeParam) ? "owner" : "accountant";

        List<ReconciliationCaseResult> cases = snapshot.casesByMerchantId()
                .getOrDefault(merchantId, List.of());
        List<NonSalesStatementResult> nonSales = snapshot.nonSalesByMerchantId()
                .getOrDefault(merchantId, List.of());

        MerchantOptionDto merchantDto = buildMerchantOption(merchant);
        DashboardKpiSummaryDto kpi = buildKpiSummary(snapshot, merchant, cases, nonSales);

        List<DashboardOrderItemDto> actionableAndInTransit = cases.stream()
                .filter(c -> c.isException() || c.rootCauseCode() == RootCauseCode.IN_TRANSIT)
                .map(c -> toDashboardOrderItem(snapshot, c))
                .toList();

        List<NonSalesItemDto> nonSalesItems = buildNonSalesItems(nonSales);
        String ownerGreeting = buildOwnerGreeting(merchant, kpi);

        return new MerchantDashboardResponse(
                merchantDto,
                EvidenceBuilderSupport.AS_OF_DATE_LABEL,
                viewMode,
                kpi,
                actionableAndInTransit,
                nonSalesItems,
                PiiMasker.ACCOUNT_MASKED,
                ownerGreeting
        );
    }

    public MerchantExceptionListResponse getExceptions(
            String merchantId,
            String bucketFilter,
            String priorityFilter,
            String rootCauseFilter,
            String channelFilter) {
        Snapshot snapshot = snapshotService.getSnapshot();
        requireMerchant(snapshot, merchantId);

        List<ReconciliationCaseResult> cases = snapshot.casesByMerchantId()
                .getOrDefault(merchantId, List.of());

        List<ReconciliationCaseResult> filtered = cases.stream()
                .filter(c -> c.isException() || c.rootCauseCode() == RootCauseCode.IN_TRANSIT)
                .filter(c -> bucketFilter == null || bucketFilter.isBlank()
                        || c.bucket().name().equalsIgnoreCase(bucketFilter.strip()))
                .filter(c -> priorityFilter == null || priorityFilter.isBlank()
                        || c.priorityTier().name().equalsIgnoreCase(priorityFilter.strip()))
                .filter(c -> rootCauseFilter == null || rootCauseFilter.isBlank()
                        || c.rootCauseCode().name().equalsIgnoreCase(rootCauseFilter.strip()))
                .filter(c -> channelFilter == null || channelFilter.isBlank()
                        || c.channelCode().equalsIgnoreCase(channelFilter.strip()))
                .toList();

        List<ExceptionOrderItemDto> exceptions = filtered.stream()
                .filter(ReconciliationCaseResult::isException)
                .map(c -> toExceptionOrderItem(snapshot, c))
                .toList();

        List<ExceptionOrderItemDto> inTransitOrders = filtered.stream()
                .filter(c -> !c.isException() && c.rootCauseCode() == RootCauseCode.IN_TRANSIT)
                .map(c -> toExceptionOrderItem(snapshot, c))
                .toList();

        long customerMoneyExposure = exceptions.stream()
                .filter(e -> e.openExposureVnd() < 0)
                .mapToLong(ExceptionOrderItemDto::openExposureVnd)
                .sum();
        long merchantReceivableExposure = exceptions.stream()
                .filter(e -> e.openExposureVnd() > 0)
                .mapToLong(ExceptionOrderItemDto::openExposureVnd)
                .sum();
        long netOpenExposure = exceptions.stream()
                .mapToLong(ExceptionOrderItemDto::openExposureVnd)
                .sum();

        return new MerchantExceptionListResponse(
                merchantId,
                EvidenceBuilderSupport.AS_OF_DATE_LABEL,
                cases.size(),
                exceptions.size(),
                inTransitOrders.size(),
                customerMoneyExposure,
                merchantReceivableExposure,
                netOpenExposure,
                exceptions,
                inTransitOrders
        );
    }

    private MerchantRecord requireMerchant(Snapshot snapshot, String merchantId) {
        MerchantRecord merchant = snapshot.merchantsById().get(merchantId);
        if (merchant == null) {
            throw new ResourceNotFoundException("Merchant not found: " + merchantId);
        }
        return merchant;
    }

    public Map<String, Object> getChannelAdviceDynamicContext(String merchantId) {
        Snapshot snapshot = snapshotService.getSnapshot();
        requireMerchant(snapshot, merchantId);
        List<ReconciliationCaseResult> cases = snapshot.casesByMerchantId()
                .getOrDefault(merchantId, List.of());

        Map<String, List<ReconciliationCaseResult>> casesByProvider = new LinkedHashMap<>();
        Map<RootCauseCode, List<ReconciliationCaseResult>> exceptionsByRootCause = new LinkedHashMap<>();
        List<String> inTransitOrderIds = new ArrayList<>();

        for (ReconciliationCaseResult c : cases) {
            String rawProvider = JdbcValueHelper.strip(c.providerCode());
            String provider = (rawProvider == null || rawProvider.isEmpty()) ? "UNKNOWN" : rawProvider;
            casesByProvider.computeIfAbsent(provider, k -> new ArrayList<>()).add(c);
            if (c.isException()) {
                exceptionsByRootCause.computeIfAbsent(c.rootCauseCode(), k -> new ArrayList<>()).add(c);
            }
            if (c.rootCauseCode() == RootCauseCode.IN_TRANSIT) {
                inTransitOrderIds.add(c.orderId());
            }
        }

        List<Map<String, Object>> providerBreakdown = casesByProvider.entrySet().stream()
                .map(e -> {
                    GroupKpiMetrics m = computeGroupKpiMetrics(snapshot, e.getValue());
                    Map<String, Object> item = new LinkedHashMap<>();
                    item.put("providerCode", e.getKey());
                    item.put("ordersCount", m.count());
                    item.put("gmvVnd", m.gmv());
                    item.put("exceptionCount", m.exceptions());
                    item.put("matchRate", m.matchRate());
                    item.put("effectiveFeeBps", m.effectiveFeeBps());
                    item.put("deductionsVnd", m.deductionsSum());
                    item.put("openExposureVnd", m.openExposure());
                    item.put("inTransitCount", m.inTransit());
                    item.put("avgSettlementDays", m.avgDays());
                    return item;
                })
                .toList();

        List<Map<String, Object>> topRootCauses = exceptionsByRootCause.entrySet().stream()
                .map(e -> {
                    long totalExp = e.getValue().stream().mapToLong(ReconciliationCaseResult::openExposureVnd).sum();
                    Map<String, Object> item = new LinkedHashMap<>();
                    item.put("rootCauseCode", e.getKey().name());
                    item.put("rootCauseLabelVi", e.getKey().nameVi());
                    item.put("bucket", e.getKey().bucketType().name());
                    item.put("priorityTier", e.getKey().priorityTier().name());
                    item.put("count", e.getValue().size());
                    item.put("totalOpenExposureVnd", totalExp);
                    return item;
                })
                .sorted((a, b) -> {
                    int cmp = Integer.compare((Integer) b.get("count"), (Integer) a.get("count"));
                    if (cmp != 0) {
                        return cmp;
                    }
                    return Long.compare(
                            Math.abs((Long) b.get("totalOpenExposureVnd")),
                            Math.abs((Long) a.get("totalOpenExposureVnd")));
                })
                .toList();

        Map<String, Object> ctx = new LinkedHashMap<>();
        ctx.put("providerBreakdown", providerBreakdown);
        ctx.put("topRootCauses", topRootCauses);
        ctx.put("inTransitOrderIds", inTransitOrderIds);
        return ctx;
    }

    private MerchantOptionDto buildMerchantOption(MerchantRecord m) {
        boolean household = "household".equalsIgnoreCase(m.businessType());
        String typeLabel = (household ? "Hộ KD" : "SME") + " • " + m.bankName();
        return new MerchantOptionDto(
                m.merchantId(),
                m.tradeName(),
                typeLabel,
                m.bankName(),
                household,
                PiiMasker.ACCOUNT_MASKED
        );
    }

    private DashboardKpiSummaryDto buildKpiSummary(
            Snapshot snapshot,
            MerchantRecord merchant,
            List<ReconciliationCaseResult> cases,
            List<NonSalesStatementResult> nonSales) {

        int totalOrders = cases.size();
        long totalRevenue = cases.stream().mapToLong(ReconciliationCaseResult::gmvVnd).sum();
        int connectedChannels = resolveConnectedChannelsCount(merchant, cases);

        long redExposure = 0L;
        int redCount = 0;
        long yellowExposure = 0L;
        int yellowCount = 0;
        int p2Count = 0;
        int p3Count = 0;
        long greenAmount = 0L;
        int greenCount = 0;
        int unresolvedCount = 0;
        long customerMoneyExposure = 0L;
        long merchantReceivableExposure = 0L;

        long totalFeesForBps = 0L;
        long totalDeductions = 0L;
        long settledBasisVnd = 0L;
        long settlementDaysSum = 0L;
        int settledDaysCount = 0;

        int b0To7Count = 0;
        long b0To7Vnd = 0L;
        int b8To30Count = 0;
        long b8To30Vnd = 0L;
        int b31To60Count = 0;
        long b31To60Vnd = 0L;
        int bOver60Count = 0;
        long bOver60Vnd = 0L;

        int chargebackCount = 0;
        Set<String> refundOrderIds = new LinkedHashSet<>();

        Map<String, List<ReconciliationCaseResult>> casesByChannel = new LinkedHashMap<>();
        for (ReconciliationCaseResult c : cases) {
            casesByChannel.computeIfAbsent(c.channelCode(), k -> new ArrayList<>()).add(c);

            if (c.bucket() == BucketType.RED) {
                redCount++;
                redExposure += c.openExposureVnd();
            } else if (c.bucket() == BucketType.YELLOW) {
                yellowCount++;
                yellowExposure += c.openExposureVnd();
                if (c.priorityTier() == PriorityTier.P2) {
                    p2Count++;
                } else {
                    p3Count++;
                }
            }
            if (c.rootCauseCode() == RootCauseCode.IN_TRANSIT) {
                greenCount++;
                greenAmount += c.contractualNetVnd() != null ? c.contractualNetVnd() : c.customerPayableVnd();
            }
            if (c.rootCauseCode() == RootCauseCode.CHARGEBACK) {
                chargebackCount++;
            }
            if (c.isException()) {
                unresolvedCount++;
                if (c.openExposureVnd() < 0) {
                    customerMoneyExposure += c.openExposureVnd();
                } else if (c.openExposureVnd() > 0) {
                    merchantReceivableExposure += c.openExposureVnd();
                }

                long ageDays = computeCaseAgeDays(snapshot, c);
                long absExp = Math.abs(c.openExposureVnd());
                if (ageDays <= 7) {
                    b0To7Count++;
                    b0To7Vnd += absExp;
                } else if (ageDays <= 30) {
                    b8To30Count++;
                    b8To30Vnd += absExp;
                } else if (ageDays <= 60) {
                    b31To60Count++;
                    b31To60Vnd += absExp;
                } else {
                    bOver60Count++;
                    bOver60Vnd += absExp;
                }
            }

            if (snapshot.refundsByOrderId().containsKey(c.orderId())
                    || c.paymentIds().stream().anyMatch(pid -> snapshot.refundsByPaymentId().containsKey(pid))) {
                refundOrderIds.add(c.orderId());
            }

            OrderDeductionMetrics dm = computeOrderDeductionsAndDays(snapshot, c);
            totalFeesForBps += dm.feeCommissionWithholdingVnd();
            totalDeductions += dm.totalDeductionsVnd();
            settledBasisVnd += dm.settledBasisVnd();
            if (dm.settlementDays() != null) {
                settlementDaysSum += dm.settlementDays();
                settledDaysCount++;
            }
        }

        double matchRate = totalOrders == 0 ? 100.0
                : evidenceSupport.round2((totalOrders - unresolvedCount) * 100.0 / totalOrders);
        int nonInTransitOrders = totalOrders - greenCount;
        double settledMatchRate = nonInTransitOrders <= 0 ? 100.0
                : evidenceSupport.round2((nonInTransitOrders - unresolvedCount) * 100.0 / nonInTransitOrders);
        long grossOpenExposure = Math.abs(customerMoneyExposure) + merchantReceivableExposure;
        long periodAdjustmentsVnd = snapshot.summary().periodAdjustments().stream()
                .filter(pa -> merchant.merchantId().equals(pa.merchantId()))
                .mapToLong(PeriodAdjustmentResult::amountVnd)
                .sum();
        long effectiveFeeBps = settledBasisVnd > 0
                ? (totalFeesForBps * 10_000L + settledBasisVnd / 2L) / settledBasisVnd
                : 0L;
        double avgSettlementDays = settledDaysCount > 0
                ? evidenceSupport.round2((double) settlementDaysSum / settledDaysCount)
                : 0.0;

        String yellowBreakdownLabel = yellowCount == 0
                ? "0 đơn quá hạn / sai sổ"
                : yellowCount + " đơn (" + p2Count + " quá hạn/thất thoát + " + p3Count + " lỗi sổ)";

        List<ChannelKpiDto> channelBreakdown = casesByChannel.entrySet().stream()
                .map(entry -> buildChannelKpi(snapshot, entry.getKey(), entry.getValue()))
                .toList();

        AgeingBucketsDto ageing = new AgeingBucketsDto(
                b0To7Count, b0To7Vnd,
                b8To30Count, b8To30Vnd,
                b31To60Count, b31To60Vnd,
                bOver60Count, bOver60Vnd,
                greenCount, greenAmount
        );

        SalesVsNonSalesSummaryDto salesVsNonSales = buildSalesVsNonSales(
                snapshot, merchant.merchantId(), totalOrders, totalRevenue, nonSales);

        RmRiskSignalsDto rmRiskSignals = buildRmRiskSignals(
                snapshot, merchant.merchantId(), totalOrders,
                refundOrderIds.size(), chargebackCount,
                redCount, customerMoneyExposure, salesVsNonSales);

        return new DashboardKpiSummaryDto(
                totalOrders,
                totalRevenue,
                connectedChannels,
                redExposure,
                redCount,
                yellowExposure,
                yellowCount,
                yellowBreakdownLabel,
                greenAmount,
                greenCount,
                matchRate,
                effectiveFeeBps,
                totalDeductions,
                avgSettlementDays,
                unresolvedCount,
                redExposure + yellowExposure,
                grossOpenExposure,
                customerMoneyExposure,
                merchantReceivableExposure,
                periodAdjustmentsVnd,
                settledMatchRate,
                channelBreakdown,
                ageing,
                salesVsNonSales,
                rmRiskSignals
        );
    }

    private record GroupKpiMetrics(
            int count,
            long gmv,
            int exceptions,
            double matchRate,
            long effectiveFeeBps,
            long deductionsSum,
            long openExposure,
            int inTransit,
            double avgDays) {
    }

    private GroupKpiMetrics computeGroupKpiMetrics(Snapshot snapshot, List<ReconciliationCaseResult> groupCases) {
        int count = groupCases.size();
        long gmv = groupCases.stream().mapToLong(ReconciliationCaseResult::gmvVnd).sum();
        int exceptions = (int) groupCases.stream().filter(ReconciliationCaseResult::isException).count();
        int inTransit = (int) groupCases.stream()
                .filter(c -> c.rootCauseCode() == RootCauseCode.IN_TRANSIT)
                .count();
        long openExposure = groupCases.stream()
                .filter(ReconciliationCaseResult::isException)
                .mapToLong(ReconciliationCaseResult::openExposureVnd)
                .sum();

        long feeSum = 0L;
        long deductionsSum = 0L;
        long basisSum = 0L;
        long daysSum = 0L;
        int daysCount = 0;

        for (ReconciliationCaseResult c : groupCases) {
            OrderDeductionMetrics dm = computeOrderDeductionsAndDays(snapshot, c);
            feeSum += dm.feeCommissionWithholdingVnd();
            deductionsSum += dm.totalDeductionsVnd();
            basisSum += dm.settledBasisVnd();
            if (dm.settlementDays() != null) {
                daysSum += dm.settlementDays();
                daysCount++;
            }
        }

        double matchRate = count == 0 ? 100.0 : evidenceSupport.round2((count - exceptions) * 100.0 / count);
        long effBps = basisSum > 0 ? (feeSum * 10_000L + basisSum / 2L) / basisSum : 0L;
        double avgDays = daysCount > 0 ? evidenceSupport.round2((double) daysSum / daysCount) : 0.0;

        return new GroupKpiMetrics(count, gmv, exceptions, matchRate, effBps, deductionsSum, openExposure, inTransit, avgDays);
    }

    private ChannelKpiDto buildChannelKpi(
            Snapshot snapshot,
            String channelCode,
            List<ReconciliationCaseResult> channelCases) {
        GroupKpiMetrics m = computeGroupKpiMetrics(snapshot, channelCases);
        return new ChannelKpiDto(
                channelCode, m.count(), m.gmv(), m.exceptions(), m.matchRate(),
                m.effectiveFeeBps(), m.deductionsSum(), m.openExposure(), m.inTransit(), m.avgDays()
        );
    }

    private SalesVsNonSalesSummaryDto buildSalesVsNonSales(
            Snapshot snapshot,
            String merchantId,
            int totalOrders,
            long totalGmv,
            List<NonSalesStatementResult> nonSales) {
        Set<String> nonSalesIds = nonSales.stream()
                .map(NonSalesStatementResult::statementLineId)
                .collect(Collectors.toSet());

        List<BankStatementRecord> merchantStmts = snapshot.bankStatementsByMerchantId()
                .getOrDefault(merchantId, List.of());

        long salesBankInflow = 0L;
        long salesBankAbs = 0L;
        for (BankStatementRecord bs : merchantStmts) {
            if (!nonSalesIds.contains(bs.statementLineId())) {
                salesBankInflow += bs.amountVnd();
                salesBankAbs += Math.abs(bs.amountVnd());
            }
        }

        long nonSalesAbs = 0L;
        long nonSalesNet = 0L;
        long interestVnd = 0L;
        long bankFeeVnd = 0L;
        long capitalInjectionVnd = 0L;
        int amlCount = 0;

        for (NonSalesStatementResult n : nonSales) {
            nonSalesAbs += Math.abs(n.amountVnd());
            nonSalesNet += n.amountVnd();
            if (n.amlSignal()) {
                amlCount++;
                capitalInjectionVnd += n.amountVnd();
            } else if ("NON_SALES_INTEREST".equals(n.category())) {
                interestVnd += n.amountVnd();
            } else {
                bankFeeVnd += n.amountVnd();
            }
        }

        double denom = (double) (salesBankAbs + nonSalesAbs);
        double nonSalesShare = denom > 0 ? evidenceSupport.round2(nonSalesAbs * 100.0 / denom) : 0.0;

        return new SalesVsNonSalesSummaryDto(
                totalOrders,
                totalGmv,
                salesBankInflow,
                nonSales.size(),
                nonSalesAbs,
                nonSalesNet,
                interestVnd,
                bankFeeVnd,
                capitalInjectionVnd,
                nonSalesShare,
                amlCount
        );
    }

    private RmRiskSignalsDto buildRmRiskSignals(
            Snapshot snapshot,
            String merchantId,
            int totalOrders,
            int refundCount,
            int chargebackCount,
            int redCount,
            long customerMoneyExposure,
            SalesVsNonSalesSummaryDto salesVsNonSales) {

        double refundRate = totalOrders > 0 ? evidenceSupport.round2(refundCount * 100.0 / totalOrders) : 0.0;
        double cbRate = totalOrders > 0 ? evidenceSupport.round2(chargebackCount * 100.0 / totalOrders) : 0.0;
        int ticketCount = snapshot.ticketsByMerchantId().getOrDefault(merchantId, List.of()).size();

        List<String> signals = new ArrayList<>();
        if (salesVsNonSales.amlSignalCount() > 0) {
            signals.add("AML_CAPITAL_INJECTION: Tách " + salesVsNonSales.amlSignalCount()
                    + " khoản góp vốn ngoài bán hàng ("
                    + evidenceSupport.formatVnd(salesVsNonSales.nonSalesCapitalInjectionVnd())
                    + ") khỏi Verified Revenue.");
        }
        if (salesVsNonSales.nonSalesSharePercent() >= 15.0) {
            signals.add("HIGH_NON_SALES_RATIO: Dòng tiền phi doanh thu chiếm "
                    + salesVsNonSales.nonSalesSharePercent() + "% tổng biến động sao kê.");
        }
        if (redCount > 0) {
            signals.add("CUSTOMER_MONEY_PRIORITY: Có " + redCount + " đơn thu thừa tiền khách ("
                    + evidenceSupport.formatVnd(customerMoneyExposure) + ").");
        }
        if (chargebackCount > 0) {
            signals.add("CHARGEBACK_DISPUTE: Phát hiện " + chargebackCount
                    + " giao dịch tranh chấp thẻ (" + cbRate + "%).");
        }
        if (refundRate >= 5.0) {
            signals.add("ELEVATED_REFUND_RATE: Tỷ lệ hoàn tiền đạt " + refundRate + "% (" + refundCount + " đơn).");
        }

        return new RmRiskSignalsDto(
                refundCount,
                refundRate,
                chargebackCount,
                cbRate,
                ticketCount,
                salesVsNonSales.nonSalesSharePercent(),
                salesVsNonSales.amlSignalCount(),
                signals
        );
    }

    private DashboardOrderItemDto toDashboardOrderItem(Snapshot snapshot, ReconciliationCaseResult c) {
        EvidenceRecordsDto evidence = evidenceSupport.buildEvidenceRecords(snapshot, c);
        boolean inTransit = c.rootCauseCode() == RootCauseCode.IN_TRANSIT;
        String provider = JdbcValueHelper.strip(c.providerCode());
        String channelOrProvider = provider == null
                ? c.channelCode()
                : c.channelCode() + " • " + provider + " • " + c.rootCauseCode().nameVi();

        String expectedLabel = inTransit && c.graceDeadline() != null
                ? evidenceSupport.formatShortDate(c.expectedPayoutDate())
                + " (+1 ngày ân hạn đến " + evidenceSupport.formatShortDate(c.graceDeadline()) + ")"
                : null;
        String graceNote = inTransit && c.graceDeadline() != null
                ? "Chưa cần hành động, chờ đến hết " + evidenceSupport.formatShortDate(c.graceDeadline()) + " (+1 ngày ân hạn)"
                : null;

        String accountantSummary = evidenceSupport.maskText(c.findingSummary());
        String ownerSummary = buildOwnerShortSummary(c);

        String ctaAccountant = inTransit
                ? "Chưa đến hạn khiếu nại"
                : c.bucket() == BucketType.RED
                        ? "Xem & Hoàn tiền (→ Màn 2)"
                        : c.affectsBooks()
                                ? "Xem & Chỉnh sổ (→ Màn 2)"
                                : "Xem & Đề xuất (→ Màn 2)";
        String ctaOwner = inTransit
                ? "Chưa đến hạn khiếu nại"
                : c.bucket() == BucketType.RED
                        ? "Xem & Hoàn tiền khách →"
                        : c.openExposureVnd() > 0
                                ? "Xem & Đòi tiền →"
                                : "Xem & Xác nhận →";

        return new DashboardOrderItemDto(
                c.orderId(),
                c.merchantId(),
                c.bucket().name(),
                c.priorityTier().name(),
                c.rootCauseCode().name(),
                channelOrProvider,
                c.openExposureVnd(),
                c.gmvVnd(),
                c.approvalRequiredLevels(),
                inTransit,
                expectedLabel,
                graceNote,
                PiiMasker.BUYER_NAME_MASKED,
                PiiMasker.PHONE_MASKED,
                PiiMasker.ADDRESS_MASKED,
                accountantSummary,
                ownerSummary,
                ctaAccountant,
                ctaOwner,
                evidence
        );
    }

    private ExceptionOrderItemDto toExceptionOrderItem(Snapshot snapshot, ReconciliationCaseResult c) {
        EvidenceRecordsDto evidence = evidenceSupport.buildEvidenceRecords(snapshot, c);
        return new ExceptionOrderItemDto(
                c.orderId(),
                c.merchantId(),
                c.bucket().name(),
                c.priorityTier().name(),
                c.rootCauseCode().name(),
                c.rootCauseCode().nameVi(),
                c.channelCode(),
                c.providerCode(),
                c.methodCode(),
                c.gmvVnd(),
                c.contractualNetVnd(),
                c.actualSettledVnd(),
                c.openExposureVnd(),
                evidenceSupport.formatDate(c.expectedPayoutDate()),
                evidenceSupport.formatDate(c.graceDeadline()),
                c.rootCauseCode() == RootCauseCode.IN_TRANSIT,
                c.isException(),
                c.affectsBooks(),
                c.approvalRequiredLevels(),
                c.defaultOwner(),
                evidenceSupport.maskText(c.findingSummary()),
                evidence
        );
    }

    private List<NonSalesItemDto> buildNonSalesItems(List<NonSalesStatementResult> nonSales) {
        long capitalSum = 0L;
        long interestSum = 0L;
        long feeSum = 0L;
        boolean hasAml = false;
        boolean hasInterest = false;
        boolean hasFee = false;

        for (NonSalesStatementResult n : nonSales) {
            if (n.amlSignal()) {
                hasAml = true;
                capitalSum += n.amountVnd();
            } else if ("NON_SALES_INTEREST".equals(n.category())) {
                hasInterest = true;
                interestSum += n.amountVnd();
            } else {
                hasFee = true;
                feeSum += n.amountVnd();
            }
        }

        List<NonSalesItemDto> items = new ArrayList<>();
        if (hasAml) {
            items.add(new NonSalesItemDto("Bổ sung vốn", "Tiền chủ quán góp thêm vốn", capitalSum, "Kiểm tra"));
        }
        if (hasInterest) {
            items.add(new NonSalesItemDto("Lãi ngân hàng", "Lãi ngân hàng", interestSum, null));
        }
        if (hasFee) {
            items.add(new NonSalesItemDto("Phí tài khoản", "Phí tài khoản", feeSum, null));
        }
        return items;
    }

    private String buildOwnerGreeting(MerchantRecord m, DashboardKpiSummaryDto kpi) {
        String prefix = "Chào " + m.tradeName() + "! Đã kiểm tra " + kpi.totalOrdersCount()
                + " đơn (" + evidenceSupport.formatVnd(kpi.totalRevenueVnd()) + ") trên "
                + kpi.connectedChannelsCount() + " kênh bán";
        if (kpi.redCount() > 0) {
            return prefix + " — phát hiện " + kpi.redCount()
                    + " đơn thu thừa tiền khách (" + evidenceSupport.formatVnd(kpi.redExposureVnd())
                    + ") cần ưu tiên hoàn ngay.";
        }
        if (kpi.yellowCount() > 0 && kpi.merchantReceivableExposureVnd() > 0) {
            return prefix + " — có " + kpi.yellowCount() + " đơn cần kiểm tra ("
                    + evidenceSupport.formatVnd(kpi.merchantReceivableExposureVnd(), true) + ").";
        }
        if (kpi.yellowCount() > 0) {
            return prefix + " — không có đơn mất tiền thật, chỉ có "
                    + kpi.yellowCount() + " đơn lệch sổ nội bộ cần xác nhận.";
        }
        return prefix + " — mọi giao dịch đều khớp hoặc đang về đúng hạn.";
    }

    private String buildOwnerShortSummary(ReconciliationCaseResult c) {
        return switch (c.rootCauseCode()) {
            case DUPLICATE_CAPTURE -> "Khách bị trừ tiền 2 lần cho cùng 1 đơn (dư "
                    + evidenceSupport.formatVnd(Math.abs(c.openExposureVnd()))
                    + "). Cần xác nhận hoàn tiền cho khách.";
            case CANCEL_NOT_REFUNDED -> "Đơn đã hủy nhưng chưa hoàn lại "
                    + evidenceSupport.formatVnd(Math.abs(c.openExposureVnd())) + " cho khách.";
            case COD_NOT_REMITTED -> "Đơn giao thu hộ COD đã quá hạn đối soát, cần đòi "
                    + evidenceSupport.formatVnd(c.openExposureVnd()) + ".";
            case IN_TRANSIT -> "Tiền đang trên đường về đúng hạn quyết toán, chưa cần khiếu nại.";
            default -> c.openExposureVnd() > 0
                    ? c.rootCauseCode().nameVi() + " (" + evidenceSupport.formatVnd(c.openExposureVnd(), true) + ")."
                    : "Tiền đã về đủ, chỉ cần kiểm tra/cập nhật lại sổ nội bộ (" + c.rootCauseCode().nameVi() + ").";
        };
    }

    private int resolveConnectedChannelsCount(MerchantRecord m, List<ReconciliationCaseResult> cases) {
        String raw = JdbcValueHelper.strip(m.channels());
        if (raw != null) {
            return (int) Arrays.stream(raw.split("\\|"))
                    .map(String::strip)
                    .filter(s -> !s.isEmpty())
                    .distinct()
                    .count();
        }
        return (int) cases.stream().map(ReconciliationCaseResult::channelCode).distinct().count();
    }

    private long computeCaseAgeDays(Snapshot snapshot, ReconciliationCaseResult c) {
        LocalDate refDate = c.expectedPayoutDate();
        if (refDate == null) {
            OrderRecord order = snapshot.ordersById().get(c.orderId());
            if (order != null && order.orderTime() != null) {
                refDate = order.orderTime().withZoneSameInstant(JdbcValueHelper.VN_ZONE).toLocalDate();
            }
        }
        if (refDate == null) {
            return 0L;
        }
        return Math.max(0L, ChronoUnit.DAYS.between(refDate, SandboxCalendar.AS_OF_DATE));
    }

    private record OrderDeductionMetrics(
            long feeCommissionWithholdingVnd,
            long totalDeductionsVnd,
            long settledBasisVnd,
            Long settlementDays) {
    }

    private OrderDeductionMetrics computeOrderDeductionsAndDays(Snapshot snapshot, ReconciliationCaseResult c) {
        List<SettlementLineRecord> lines = evidenceSupport.resolveOrderSettlementLines(snapshot, c);
        long feeCommissionWithholding = 0L;
        long penalty = 0L;
        boolean hasSettledFinancialLine = false;

        for (SettlementLineRecord sl : lines) {
            switch (sl.lineType()) {
                case "payment_fee", "commission", "withholding" -> {
                    feeCommissionWithholding += Math.abs(sl.amountVnd());
                    hasSettledFinancialLine = true;
                }
                case "penalty" -> {
                    penalty += Math.abs(sl.amountVnd());
                    hasSettledFinancialLine = true;
                }
                case "sale", "platform_subsidy" -> hasSettledFinancialLine = true;
                default -> { }
            }
        }

        long basis = hasSettledFinancialLine ? c.customerPayableVnd() : 0L;
        Long settlementDays = resolveSettlementDays(snapshot, c);

        return new OrderDeductionMetrics(
                feeCommissionWithholding,
                feeCommissionWithholding + penalty,
                basis,
                settlementDays
        );
    }

    private Long resolveSettlementDays(Snapshot snapshot, ReconciliationCaseResult c) {
        if (c.settlementIds().isEmpty() && c.bankStatementIds().isEmpty()) {
            return null;
        }
        OrderRecord order = snapshot.ordersById().get(c.orderId());
        if (order == null || order.orderTime() == null) {
            return null;
        }
        LocalDate orderDate = order.orderTime().withZoneSameInstant(JdbcValueHelper.VN_ZONE).toLocalDate();

        LocalDate payoutDate = null;
        for (String bnkId : c.bankStatementIds()) {
            BankStatementRecord bs = snapshot.bankStatementsById().get(bnkId);
            if (bs != null && bs.bookingDate() != null) {
                String bankRef = JdbcValueHelper.strip(bs.bankRef());
                if (bankRef == null || !bankRef.startsWith("CB-")) {
                    payoutDate = bs.bookingDate();
                    break;
                }
            }
        }
        if (payoutDate == null) {
            for (String stlId : c.settlementIds()) {
                SettlementRecord stl = snapshot.settlementsById().get(stlId);
                if (stl != null && stl.settlementDate() != null) {
                    payoutDate = stl.settlementDate();
                    break;
                }
            }
        }
        if (payoutDate == null) {
            return null;
        }
        return Math.max(0L, ChronoUnit.DAYS.between(orderDate, payoutDate));
    }
}
