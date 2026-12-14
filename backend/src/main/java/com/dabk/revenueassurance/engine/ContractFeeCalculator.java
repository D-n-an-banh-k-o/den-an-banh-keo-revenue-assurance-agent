package com.dabk.revenueassurance.engine;

import com.dabk.revenueassurance.domain.model.ContractRecord;
import com.dabk.revenueassurance.domain.model.MerchantRecord;
import com.dabk.revenueassurance.domain.model.OrderRecord;
import com.dabk.revenueassurance.domain.model.PaymentRecord;
import com.dabk.revenueassurance.domain.model.SettlementLineRecord;
import java.time.LocalDate;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.springframework.stereotype.Component;

/**
 * Deterministic contract lookup, card rail resolution, fee rounding, VAT,
 * and contractual net calculation strictly following Appendix A.
 */
@Component
public class ContractFeeCalculator {

    public record SelectedContract(
            ContractRecord contract,
            boolean railIndeterminate,
            boolean railAssumedDomestic
    ) {
    }

    public record ContractualAmounts(
            long sellerBasisVnd,
            long customerPayableVnd,
            long processingFeeVnd,
            long commissionVnd,
            long payoutDeductionVnd,
            long vatVnd,
            Long contractualNetVnd,
            long exposureNetBasisVnd
    ) {
    }

    /**
     * Appendix A rounding: (amt * bps + 5000) // 10000.
     */
    public long roundBps(long amountVnd, int bps) {
        return Math.floorDiv(amountVnd * bps + 5000L, 10000L);
    }

    /**
     * Computes VAT included in price when merchant.vat_registered == 1.
     */
    public long calcVatVnd(OrderRecord order, MerchantRecord merchant) {
        if (merchant == null || !merchant.vatRegistered() || order.vatRateBps() <= 0) {
            return 0L;
        }
        long vatBasis = ("POS".equals(order.channelCode()) || "WEB".equals(order.channelCode()))
                ? order.customerPayableVnd()
                : order.sellerBasisVnd();
        return Math.floorDiv(vatBasis * order.vatRateBps(), 10000L + order.vatRateBps());
    }

    public List<ContractRecord> findEffectiveContracts(
            List<ContractRecord> merchantContracts,
            String providerCode,
            String methodCode,
            LocalDate txnDate) {
        return merchantContracts.stream()
                .filter(c -> c.providerCode().equals(providerCode)
                        && c.methodCode().equals(methodCode)
                        && c.isEffectiveOn(txnDate))
                .toList();
    }

    public SelectedContract selectContractAndCardRail(
            List<ContractRecord> merchantContracts,
            OrderRecord order,
            PaymentRecord payment,
            List<SettlementLineRecord> orderSettlementLines,
            LocalDate txnDate) {
        List<ContractRecord> candidates = findEffectiveContracts(
                merchantContracts, payment.providerCode(), payment.methodCode(), txnDate);

        if (candidates.isEmpty()) {
            throw new IllegalStateException("No effective contract found for merchant=" + order.merchantId()
                    + ", provider=" + payment.providerCode()
                    + ", method=" + payment.methodCode()
                    + ", date=" + txnDate);
        }

        if (!"CARD".equals(payment.methodCode()) || candidates.size() == 1) {
            return new SelectedContract(candidates.getFirst(), false, false);
        }

        Set<Long> actualFees = collectActualCardFees(payment, orderSettlementLines);
        long paidAmount = payment.amountVnd();

        List<ContractRecord> matched = candidates.stream()
                .filter(c -> actualFees.contains(roundBps(paidAmount, c.percentBps()) + c.fixedFeeVnd()))
                .toList();

        if (matched.size() == 1) {
            return new SelectedContract(matched.getFirst(), false, false);
        }

        // Neither rail matches actual charged fee (e.g. FEE_OVERCHARGE on CARD like ORD-00223).
        // Per Appendix A & reconciliation-rules.md:
        // - Practice set leaves contractual_net_vnd blank (railIndeterminate = true).
        // - Exposure analysis falls back to CARD_DOM and flags the assumption.
        ContractRecord domFallback = candidates.stream()
                .filter(c -> "CARD_DOM".equals(c.railCode()))
                .findFirst()
                .orElse(candidates.getFirst());

        return new SelectedContract(domFallback, true, true);
    }

    public ContractualAmounts calcContractualNet(
            OrderRecord order,
            MerchantRecord merchant,
            PaymentRecord payment,
            SelectedContract selectedContract) {
        ContractRecord contract = selectedContract.contract();
        long sellerBasis = order.gmvVnd() - order.discountMerchantVnd();
        long customerPayable = sellerBasis - order.discountPlatformVnd() + order.shippingCustomerVnd();
        long feeBasis = (payment != null && "partial".equals(payment.status()))
                ? payment.amountVnd()
                : customerPayable;

        long processingFee = roundBps(feeBasis, contract.percentBps())
                + roundBps(feeBasis, contract.paymentFeeBps())
                + contract.fixedFeeVnd();
        long commission = roundBps(sellerBasis, contract.commissionBps());
        long payoutDeduction = roundBps(sellerBasis, contract.withholdingBps());
        long vat = calcVatVnd(order, merchant);

        long net = sellerBasis
                + order.discountPlatformVnd()
                + order.shippingCustomerVnd()
                - processingFee
                - commission
                - payoutDeduction
                - order.shippingMerchantVnd();

        Long officialNet = (payment != null
                && payment.isSuccessfulCaptureOrCodCollected()
                && !selectedContract.railIndeterminate())
                ? net
                : null;

        return new ContractualAmounts(
                sellerBasis,
                customerPayable,
                processingFee,
                commission,
                payoutDeduction,
                vat,
                officialNet,
                net
        );
    }

    private Set<Long> collectActualCardFees(
            PaymentRecord payment,
            List<SettlementLineRecord> orderSettlementLines) {
        Set<Long> fees = new HashSet<>();
        if (payment.feeVnd() != null) {
            fees.add(Math.abs(payment.feeVnd()));
        }
        if (orderSettlementLines != null) {
            for (SettlementLineRecord sl : orderSettlementLines) {
                if ("payment_fee".equals(sl.lineType())) {
                    fees.add(Math.abs(sl.amountVnd()));
                }
            }
        }
        return fees;
    }
}
