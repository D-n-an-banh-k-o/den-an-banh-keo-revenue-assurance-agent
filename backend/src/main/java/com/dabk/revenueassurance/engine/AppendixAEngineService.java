package com.dabk.revenueassurance.engine;

import com.dabk.revenueassurance.domain.model.AppendixAEntitlementResult;
import com.dabk.revenueassurance.domain.model.ContractRecord;
import com.dabk.revenueassurance.domain.model.MerchantRecord;
import com.dabk.revenueassurance.domain.model.OrderRecord;
import com.dabk.revenueassurance.domain.model.PaymentRecord;
import com.dabk.revenueassurance.domain.model.SettlementLineRecord;
import com.dabk.revenueassurance.domain.model.SlaPolicyRecord;
import com.dabk.revenueassurance.engine.ContractFeeCalculator.ContractualAmounts;
import com.dabk.revenueassurance.engine.ContractFeeCalculator.SelectedContract;
import com.dabk.revenueassurance.engine.KeyResolver.ResolvedOrderLinks;
import com.dabk.revenueassurance.engine.KeyResolver.ResolvedPayment;
import com.dabk.revenueassurance.engine.SandboxCalendar.PayoutSchedule;
import com.dabk.revenueassurance.repository.JdbcValueHelper;
import com.dabk.revenueassurance.repository.SourceReadRepository;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;

/**
 * Orchestrates deterministic Appendix A calculations (contractual net & expected payout date)
 * across orders read from revenue_assurance.sqlite (mode=ro).
 */
@Service
public class AppendixAEngineService {

    private final SourceReadRepository sourceReadRepository;
    private final KeyResolver keyResolver;
    private final ContractFeeCalculator feeCalculator;
    private final SandboxCalendar sandboxCalendar;

    public AppendixAEngineService(
            SourceReadRepository sourceReadRepository,
            KeyResolver keyResolver,
            ContractFeeCalculator feeCalculator,
            SandboxCalendar sandboxCalendar) {
        this.sourceReadRepository = sourceReadRepository;
        this.keyResolver = keyResolver;
        this.feeCalculator = feeCalculator;
        this.sandboxCalendar = sandboxCalendar;
    }

    public Map<String, AppendixAEntitlementResult> evaluateAllOrders() {
        List<OrderRecord> orders = sourceReadRepository.loadAllOrders();
        Map<String, MerchantRecord> merchants = sourceReadRepository.loadAllMerchants().stream()
                .collect(Collectors.toMap(MerchantRecord::merchantId, m -> m));
        List<PaymentRecord> payments = sourceReadRepository.loadAllPayments();
        List<SettlementLineRecord> settlementLines = sourceReadRepository.loadAllSettlementLines();
        Map<String, List<ContractRecord>> contractsByMerchant = sourceReadRepository.loadAllContracts().stream()
                .collect(Collectors.groupingBy(ContractRecord::merchantId));
        Map<String, SlaPolicyRecord> slaByKey = sourceReadRepository.loadAllSlaPolicies().stream()
                .collect(Collectors.toMap(
                        s -> slaKey(s.providerCode(), s.methodCode()), s -> s));

        ResolvedOrderLinks links = keyResolver.resolve(orders, payments, settlementLines);
        Map<String, AppendixAEntitlementResult> results = new LinkedHashMap<>();

        for (OrderRecord order : orders) {
            MerchantRecord merchant = merchants.get(order.merchantId());
            List<ResolvedPayment> orderPayments = links.paymentsByOrderId().getOrDefault(order.orderId(), List.of());
            List<SettlementLineRecord> orderSettlementLines =
                    links.settlementLinesByOrderId().getOrDefault(order.orderId(), List.of());
            List<ContractRecord> merchantContracts =
                    contractsByMerchant.getOrDefault(order.merchantId(), List.of());

            results.put(order.orderId(), evaluateSingleOrder(
                    order, merchant, orderPayments, orderSettlementLines, merchantContracts, slaByKey));
        }
        return results;
    }

    public AppendixAEntitlementResult evaluateSingleOrder(
            OrderRecord order,
            MerchantRecord merchant,
            List<ResolvedPayment> orderPayments,
            List<SettlementLineRecord> orderSettlementLines,
            List<ContractRecord> merchantContracts,
            Map<String, SlaPolicyRecord> slaByKey) {

        ResolvedPayment validRp = orderPayments.stream()
                .filter(rp -> rp.payment().isSuccessfulCaptureOrCodCollected())
                .findFirst()
                .orElse(null);

        if (validRp == null) {
            boolean anyMismatch = orderPayments.stream().anyMatch(ResolvedPayment::mappingMismatch);
            return new AppendixAEntitlementResult(
                    order.orderId(), order.merchantId(), null, null, null,
                    false, false, anyMismatch,
                    null, null, null, null, null, null,
                    null, null, null, null, null, false, false
            );
        }

        PaymentRecord payment = validRp.payment();
        LocalDate txnDate = sandboxCalendar.resolveStartTime(order, payment)
                .withZoneSameInstant(JdbcValueHelper.VN_ZONE)
                .toLocalDate();

        SelectedContract selected = feeCalculator.selectContractAndCardRail(
                merchantContracts, order, payment, orderSettlementLines, txnDate);

        ContractualAmounts amounts = feeCalculator.calcContractualNet(order, merchant, payment, selected);
        SlaPolicyRecord sla = slaByKey.get(slaKey(payment.providerCode(), payment.methodCode()));
        PayoutSchedule schedule = sandboxCalendar.calcExpectedPayoutDate(
                order, payment, selected.contract(), sla);

        return new AppendixAEntitlementResult(
                order.orderId(),
                order.merchantId(),
                payment.paymentId(),
                selected.contract().contractId(),
                selected.contract().railCode(),
                selected.railIndeterminate(),
                selected.railAssumedDomestic(),
                validRp.mappingMismatch(),
                amounts.sellerBasisVnd(),
                amounts.customerPayableVnd(),
                amounts.processingFeeVnd(),
                amounts.commissionVnd(),
                amounts.payoutDeductionVnd(),
                amounts.vatVnd(),
                amounts.contractualNetVnd(),
                amounts.exposureNetBasisVnd(),
                schedule.baseDate(),
                schedule.expectedPayoutDate(),
                schedule.graceDeadline(),
                schedule.inTransit(),
                schedule.overdue()
        );
    }

    private String slaKey(String providerCode, String methodCode) {
        return providerCode + "::" + methodCode;
    }
}
