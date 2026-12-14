package com.algologs.repository;

import com.algologs.entity.Analysis;
import com.algologs.entity.AnalysisStatus;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface AnalysisRepository extends JpaRepository<Analysis, Long> {

    /**
     * Result cache: the most recent {@code DONE} analysis of the same (normalized) code hash created
     * after {@code cutoff} (e.g. now − 7 days).
     */
    @Query("""
            select a from Analysis a
            where a.codeHash = :codeHash
              and a.status = com.algologs.entity.AnalysisStatus.DONE
              and a.createdAt > :cutoff
            order by a.createdAt desc, a.id desc
            limit 1
            """)
    Optional<Analysis> findLatestDoneByCodeHashCreatedAfter(
            @Param("codeHash") String codeHash, @Param("cutoff") Instant cutoff);

    /**
     * Stuck-job recovery: {@code RUNNING} jobs whose {@code started_at} is older than {@code cutoff}
     * (e.g. now − 3 minutes), oldest first. A {@code RUNNING} job without {@code started_at} is also
     * considered stuck.
     */
    @Query("""
            select a from Analysis a
            where a.status = com.algologs.entity.AnalysisStatus.RUNNING
              and (a.startedAt is null or a.startedAt < :cutoff)
            order by a.startedAt asc nulls first, a.id asc
            """)
    List<Analysis> findRunningStartedBefore(@Param("cutoff") Instant cutoff);

    long countByStatus(AnalysisStatus status);
}
