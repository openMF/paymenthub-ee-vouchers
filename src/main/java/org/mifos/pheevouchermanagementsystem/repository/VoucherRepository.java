package org.mifos.pheevouchermanagementsystem.repository;

import java.util.Optional;
import org.mifos.pheevouchermanagementsystem.domain.Voucher;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

public interface VoucherRepository extends JpaRepository<Voucher, Long>, JpaSpecificationExecutor<Voucher> {

    Boolean existsByRequestId(String requestId);

    Boolean existsByBatchId(String batchId);

    Boolean existsByInstructionId(String instructionId);

    Boolean existsBySerialNo(String serialNo);

    Boolean existsByVoucherNo(String voucherNo);

    Optional<Voucher> findBySerialNo(String serialNo);

    Optional<Voucher> findByVoucherNo(String voucherNo);

    Page<Voucher> findByRegisteringInstitutionId(String registeringInstitutionId, Pageable pageable);

    /**
     * Moves a voucher from one status to another in one statement, only if it still has the first: 1 if it moved, 0 if
     * it didn't. Two redemptions of one voucher can't both claim it, and a repeated failure job can't re-open a voucher
     * another redemption has since claimed (PHEE-578).
     */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Transactional
    @Query("update Voucher v set v.status = :to where v.serialNo = :serialNo and v.status = :from")
    int changeStatus(@Param("serialNo") String serialNo, @Param("from") String from, @Param("to") String to);
}
