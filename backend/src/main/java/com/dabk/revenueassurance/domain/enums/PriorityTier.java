package com.dabk.revenueassurance.domain.enums;

public enum PriorityTier {
    P1(1),
    P2(2),
    P3(3),
    P4(4);

    private final int rank;

    PriorityTier(int rank) {
        this.rank = rank;
    }

    public int rank() {
        return rank;
    }
}
