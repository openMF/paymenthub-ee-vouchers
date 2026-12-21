package org.mifos.pheevouchermanagementsystem.repository;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.sql.Date;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.mifos.pheevouchermanagementsystem.domain.Voucher;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** PHEE-578: a voucher's status moves in one statement, so two redemptions can't both claim it. */
@DataJpaTest(properties = { "spring.liquibase.enabled=false", "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.jpa.properties.hibernate.default_schema=" })
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class VoucherRepositoryTest {

    @Autowired
    private VoucherRepository vouchers;

    private Voucher saved(String serial) {
        return vouchers
                .save(new Voucher(serial, "hash-" + serial, BigDecimal.TEN, "USD", "g", "02", Date.valueOf(LocalDate.now().plusDays(30)),
                        LocalDateTime.now(), null, "payee", "b-" + serial, "i-" + serial, "r-" + serial, "greenbank"));
    }

    @Test
    void aStatusChangesOnlyFromTheStatusNamed() {
        saved("S1");
        assertThat(vouchers.changeStatus("S1", "02", "05")).isEqualTo(1);
        assertThat(vouchers.changeStatus("S1", "02", "05")).isZero();
        assertThat(vouchers.findBySerialNo("S1")).get().extracting(Voucher::getStatus).isEqualTo("05");
    }

    @Test
    void ofTenRedemptionsAtOnceOneClaimsTheVoucher() throws Exception {
        saved("S2");
        ExecutorService pool = Executors.newFixedThreadPool(10);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Integer>> claims = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            claims.add(pool.submit(() -> {
                start.await();
                return vouchers.changeStatus("S2", "02", "05");
            }));
        }
        start.countDown();
        int won = 0;
        for (Future<Integer> claim : claims) {
            won += claim.get();
        }
        pool.shutdown();
        assertThat(won).isEqualTo(1);
    }
}
