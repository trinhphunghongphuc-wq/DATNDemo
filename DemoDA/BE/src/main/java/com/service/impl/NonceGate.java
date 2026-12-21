package com.service.impl;

import java.math.BigInteger;
import java.util.function.LongSupplier;

/** Không tự tăng nonce, không gửi giao dịch trong lúc RPC chưa đồng bộ. */
final class NonceGate {
    @FunctionalInterface interface Read { BigInteger get() throws Exception; }
    @FunctionalInterface interface Pause { void sleep(long ms) throws InterruptedException; }

    static BigInteger await(BigInteger min, BigInteger max, Read latest, Read pending,
                            LongSupplier clock, Pause pause) throws Exception {
        long start = clock.getAsLong();
        for (;;) {
            BigInteger a = latest.get();
            BigInteger b = pending.get();
            if (a.equals(b) && a.signum() >= 0 && (min == null ||
                    (a.compareTo(min) >= 0 && a.compareTo(max) <= 0))) return a;
            long left = 120_000L - (clock.getAsLong() - start) / 1_000_000L;
            if (left <= 0) throw new IllegalStateException(
                    "Nonce chưa đồng bộ sau 120s. latest=" + a + ", pending=" + b
                            + ", expected=" + min + ".." + max + ". Kiểm tra ví và RPC.");
            try {
                pause.sleep(Math.min(3_000L, left));
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                throw ex;
            }
        }
    }
}
