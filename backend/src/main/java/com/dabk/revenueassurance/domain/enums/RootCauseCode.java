package com.dabk.revenueassurance.domain.enums;

/**
 * Exact 22 root cause codes from reference/root_causes.csv mapped to UI buckets,
 * priority tiers (P1-P4), exception flags, default owners, and book impact.
 */
public enum RootCauseCode {
    // P1 - Giỏ Đỏ (Customer-Money-First)
    DUPLICATE_CAPTURE(true, "excess", "payment_ops", PriorityTier.P1, BucketType.RED, true,
            "Bị trừ tiền hai lần"),
    CANCEL_NOT_REFUNDED(true, "excess", "merchant_finance", PriorityTier.P1, BucketType.RED, true,
            "Đơn hủy nhưng chưa hoàn khách"),

    // P2 - Giỏ Vàng (At-risk / Realized loss)
    CHARGEBACK(true, "realized", "payment_ops", PriorityTier.P2, BucketType.YELLOW, true,
            "Bị ghi nợ tranh chấp thẻ"),
    FALSE_PAYMENT_SUCCESS(true, "at_risk", "payment_ops", PriorityTier.P2, BucketType.YELLOW, true,
            "POS báo thành công nhưng không có tiền"),
    CASH_DRAWER_SHORT(true, "realized", "store_ops", PriorityTier.P2, BucketType.YELLOW, false,
            "Tiền mặt cuối ca bị thiếu"),
    COD_NOT_REMITTED(true, "at_risk", "carrier_ops", PriorityTier.P2, BucketType.YELLOW, false,
            "COD đã thu nhưng chưa nộp về"),
    SETTLEMENT_LATE(true, "at_risk", "payment_ops", PriorityTier.P2, BucketType.YELLOW, false,
            "Payout quá hạn"),
    PROVIDER_HOLD(true, "at_risk", "payment_ops", PriorityTier.P2, BucketType.YELLOW, false,
            "Nhà cung cấp đang giữ tiền"),
    FEE_OVERCHARGE(true, "at_risk", "payment_ops", PriorityTier.P2, BucketType.YELLOW, false,
            "Phí cao hơn hợp đồng"),
    SHIPPING_OMITTED(true, "at_risk", "payment_ops", PriorityTier.P2, BucketType.YELLOW, false,
            "Payout thiếu tiền ship"),
    PAYOUT_NETTING(true, "at_risk", "marketplace_ops", PriorityTier.P2, BucketType.YELLOW, false,
            "Bị phạt payout dù giao đúng hạn"),
    PARTIAL_PAYMENT(true, "at_risk", "merchant_finance", PriorityTier.P2, BucketType.YELLOW, false,
            "Khách thanh toán thiếu"),

    // P3 - Giỏ Vàng (Accounting / Unapplied / Allocation, exposure = 0, affects_books = true)
    ORDER_MAPPING_ERROR(true, "allocation", "payment_ops", PriorityTier.P3, BucketType.YELLOW, true,
            "Gắn nhầm mã đơn"),
    TRANSFER_UNMATCHED(true, "unapplied", "bank_recon", PriorityTier.P3, BucketType.YELLOW, true,
            "Báo có chưa gắn được vào đơn"),
    REFUND_NOT_SYNCED(true, "accounting", "merchant_finance", PriorityTier.P3, BucketType.YELLOW, true,
            "Đã hoàn tiền nhưng sổ chưa đảo"),
    STALE_FEE_SCHEDULE(true, "accounting", "merchant_finance", PriorityTier.P3, BucketType.YELLOW, true,
            "Nội bộ đang dùng biểu phí cũ"),
    FEE_NOT_ACCRUED(true, "accounting", "merchant_finance", PriorityTier.P3, BucketType.YELLOW, true,
            "Chưa hạch toán phí cổng"),
    COMMISSION_NOT_ACCRUED(true, "accounting", "merchant_finance", PriorityTier.P3, BucketType.YELLOW, true,
            "Chưa hạch toán hoa hồng sàn"),
    WITHHOLDING_NOT_ACCRUED(true, "accounting", "merchant_finance", PriorityTier.P3, BucketType.YELLOW, true,
            "Chưa ghi khoản khấu trừ trên payout"),
    PLATFORM_SUBSIDY_MISSING(true, "accounting", "merchant_finance", PriorityTier.P3, BucketType.YELLOW, true,
            "Chưa ghi trợ giá sàn"),

    // P4 - Giỏ Xanh (No action)
    IN_TRANSIT(false, "in_transit", "", PriorityTier.P4, BucketType.GREEN, false,
            "Tiền đang trong hạn quyết toán"),
    NONE(false, "none", "", PriorityTier.P4, BucketType.GREEN, false,
            "Khớp hoàn toàn");

    private final boolean exception;
    private final String lossStage;
    private final String defaultOwner;
    private final PriorityTier priorityTier;
    private final BucketType bucketType;
    private final boolean defaultAffectsBooks;
    private final String nameVi;

    RootCauseCode(
            boolean exception,
            String lossStage,
            String defaultOwner,
            PriorityTier priorityTier,
            BucketType bucketType,
            boolean defaultAffectsBooks,
            String nameVi) {
        this.exception = exception;
        this.lossStage = lossStage;
        this.defaultOwner = defaultOwner;
        this.priorityTier = priorityTier;
        this.bucketType = bucketType;
        this.defaultAffectsBooks = defaultAffectsBooks;
        this.nameVi = nameVi;
    }

    public boolean isException() {
        return exception;
    }

    public String lossStage() {
        return lossStage;
    }

    public String defaultOwner() {
        return defaultOwner;
    }

    public PriorityTier priorityTier() {
        return priorityTier;
    }

    public BucketType bucketType() {
        return bucketType;
    }

    public boolean defaultAffectsBooks() {
        return defaultAffectsBooks;
    }

    public String nameVi() {
        return nameVi;
    }
}
