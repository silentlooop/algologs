package com.algologs.repository;

import com.algologs.entity.Measurement;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

public interface MeasurementRepository extends JpaRepository<Measurement, Long> {

    /** All measurements of one analysis, ordered by shape then n (ascending). */
    @Query("""
            select m from Measurement m
            where m.analysisId = :analysisId
            order by m.shape asc, m.n asc
            """)
    List<Measurement> findByAnalysisIdOrderByShapeAndN(@Param("analysisId") Long analysisId);

    /** Drops partial measurements, e.g. before a stuck job is re-run. Returns the number deleted. */
    @Modifying
    @Transactional
    @Query("delete from Measurement m where m.analysisId = :analysisId")
    int deleteByAnalysisId(@Param("analysisId") Long analysisId);
}
