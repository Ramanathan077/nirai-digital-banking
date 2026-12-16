package com.banking.ledgerservice.repository;

import com.banking.ledgerservice.entity.EntryType;
import com.banking.ledgerservice.entity.LedgerAccountType;
import com.banking.ledgerservice.entity.LedgerEntry;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;

public interface LedgerEntryRepository extends JpaRepository<LedgerEntry, String> {

    interface LedgerEntryView {
        String getId();
        String getJournalId();
        String getReferenceId();
        String getEventType();
        String getDescription();
        String getAccountCode();
        LedgerAccountType getAccountType();
        EntryType getEntryType();
        BigDecimal getAmount();
        LocalDateTime getCreatedAt();
    }

    List<LedgerEntry> findByJournalIdOrderByEntryTypeAsc(String journalId);

    @Query("""
           SELECT e.id AS id,
                  e.journalId AS journalId,
                  j.referenceId AS referenceId,
                  j.eventType AS eventType,
                  j.description AS description,
                  e.accountCode AS accountCode,
                  e.accountType AS accountType,
                  e.entryType AS entryType,
                  e.amount AS amount,
                  e.createdAt AS createdAt
           FROM LedgerEntry e
           JOIN LedgerJournal j ON j.id = e.journalId
           ORDER BY e.createdAt DESC, e.entryType ASC
           """)
    List<LedgerEntryView> findRecentJoinedEntries(Pageable pageable);

    @Query("""
           SELECT e.journalId
           FROM LedgerEntry e
           WHERE e.accountCode IN :accountCodes
           GROUP BY e.journalId
           ORDER BY MAX(e.createdAt) DESC
           """)
    List<String> findRecentJournalIdsForAccounts(
            @Param("accountCodes") Collection<String> accountCodes,
            Pageable pageable);

    @Query("""
           SELECT e.id AS id,
                  e.journalId AS journalId,
                  j.referenceId AS referenceId,
                  j.eventType AS eventType,
                  j.description AS description,
                  e.accountCode AS accountCode,
                  e.accountType AS accountType,
                  e.entryType AS entryType,
                  e.amount AS amount,
                  e.createdAt AS createdAt
           FROM LedgerEntry e
           JOIN LedgerJournal j ON j.id = e.journalId
           WHERE e.journalId IN :journalIds
           ORDER BY e.createdAt DESC, e.entryType ASC
           """)
    List<LedgerEntryView> findJoinedEntriesByJournalIds(@Param("journalIds") Collection<String> journalIds);

    @Query("SELECT e.entryType, COALESCE(SUM(e.amount), 0), COUNT(e) FROM LedgerEntry e GROUP BY e.entryType")
    List<Object[]> sumAndCountGroupedByEntryType();

    @Query("SELECT e.accountCode, e.entryType, COALESCE(SUM(e.amount), 0) "
            + "FROM LedgerEntry e WHERE e.accountCode IN :accountCodes "
            + "GROUP BY e.accountCode, e.entryType")
    List<Object[]> sumByAccountCodesGrouped(@Param("accountCodes") Collection<String> accountCodes);
}
