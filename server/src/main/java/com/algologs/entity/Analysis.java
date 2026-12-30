package com.algologs.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * One analysis job: the submitted code, its lifecycle and the final result.
 *
 * <p>Measured complexities are stored as display strings (e.g. {@code "O(n²)"} or the classifier's
 * "too slow" text). {@code llmInsight} holds the serialized {@code LlmInsight} JSON as-is ({@code jsonb}),
 * or {@code null} when the LLM was unavailable. Never returned from controllers; see
 * {@code ResultAssembler}.
 */
@Entity
@Table(name = "analysis")
public class Analysis {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** The id used in URLs and topics: unguessable, unlike {@code id}. */
    @Column(name = "public_id", nullable = false, updatable = false)
    private UUID publicId = UUID.randomUUID();

    /** Null for anonymous submissions. */
    @Column(name = "user_id")
    private Long userId;

    /** Anonymous client cookie; null when signed in. */
    @Column(name = "client_id", length = 64)
    private String clientId;

    @Column(name = "code", nullable = false, columnDefinition = "text")
    private String code;

    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(name = "code_hash", nullable = false, length = 64)
    private String codeHash;

    @Column(name = "class_name", length = 100)
    private String className;

    @Column(name = "parameter_types", length = 500)
    private String parameterTypes;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private AnalysisStatus status;

    @Column(name = "error_code", length = 40)
    private String errorCode;

    @Column(name = "error_message", columnDefinition = "text")
    private String errorMessage;

    @Column(name = "measured_best", length = 100)
    private String measuredBest;

    @Column(name = "measured_average", length = 100)
    private String measuredAverage;

    @Column(name = "measured_worst", length = 100)
    private String measuredWorst;

    @Column(name = "measured_space", length = 100)
    private String measuredSpace;

    @Column(name = "confidence")
    private Double confidence;

    @Column(name = "uncertain")
    private Boolean uncertain = Boolean.FALSE;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "llm_insight", columnDefinition = "jsonb")
    private String llmInsight;

    @Column(name = "verified")
    private Boolean verified;

    @Column(name = "speedup_factor")
    private Double speedupFactor;

    @Column(name = "speedup_at_n")
    private Integer speedupAtN;

    @Column(name = "client_ip", length = 45)
    private String clientIp;

    /** "Algorithm type" dropdown value sent by the client; a hint for the LLM only, null for Auto-detect. */
    @Column(name = "algorithm_type_hint", length = 50)
    private String algorithmTypeHint;

    @Column(name = "retry_count", nullable = false)
    private int retryCount;

    @Column(name = "created_at", nullable = false, updatable = false, columnDefinition = "timestamptz")
    private Instant createdAt;

    @Column(name = "started_at", columnDefinition = "timestamptz")
    private Instant startedAt;

    @Column(name = "finished_at", columnDefinition = "timestamptz")
    private Instant finishedAt;

    protected Analysis() {
        // for JPA
    }

    /** A new {@link AnalysisStatus#QUEUED} job. */
    public Analysis(String code, String codeHash, String clientIp) {
        this.code = code;
        this.codeHash = codeHash;
        this.clientIp = clientIp;
        this.status = AnalysisStatus.QUEUED;
    }

    @PrePersist
    void onCreate() {
        if (createdAt == null) {
            createdAt = Instant.now();
        }
        if (status == null) {
            status = AnalysisStatus.QUEUED;
        }
    }

    public Long getId() {
        return id;
    }

    public UUID getPublicId() {
        return publicId;
    }

    public Long getUserId() {
        return userId;
    }

    public String getClientId() {
        return clientId;
    }

    public void setOwner(Long userId, String clientId) {
        this.userId = userId;
        this.clientId = clientId;
    }

    public String getCode() {
        return code;
    }

    public void setCode(String code) {
        this.code = code;
    }

    public String getCodeHash() {
        return codeHash;
    }

    public void setCodeHash(String codeHash) {
        this.codeHash = codeHash;
    }

    public String getClassName() {
        return className;
    }

    public void setClassName(String className) {
        this.className = className;
    }

    public String getParameterTypes() {
        return parameterTypes;
    }

    public void setParameterTypes(String parameterTypes) {
        this.parameterTypes = parameterTypes;
    }

    public AnalysisStatus getStatus() {
        return status;
    }

    public void setStatus(AnalysisStatus status) {
        this.status = status;
    }

    public String getErrorCode() {
        return errorCode;
    }

    public void setErrorCode(String errorCode) {
        this.errorCode = errorCode;
    }

    public String getErrorMessage() {
        return errorMessage;
    }

    public void setErrorMessage(String errorMessage) {
        this.errorMessage = errorMessage;
    }

    public String getMeasuredBest() {
        return measuredBest;
    }

    public void setMeasuredBest(String measuredBest) {
        this.measuredBest = measuredBest;
    }

    public String getMeasuredAverage() {
        return measuredAverage;
    }

    public void setMeasuredAverage(String measuredAverage) {
        this.measuredAverage = measuredAverage;
    }

    public String getMeasuredWorst() {
        return measuredWorst;
    }

    public void setMeasuredWorst(String measuredWorst) {
        this.measuredWorst = measuredWorst;
    }

    public String getMeasuredSpace() {
        return measuredSpace;
    }

    public void setMeasuredSpace(String measuredSpace) {
        this.measuredSpace = measuredSpace;
    }

    public Double getConfidence() {
        return confidence;
    }

    public void setConfidence(Double confidence) {
        this.confidence = confidence;
    }

    public Boolean getUncertain() {
        return uncertain;
    }

    public void setUncertain(Boolean uncertain) {
        this.uncertain = uncertain;
    }

    /** Raw {@code LlmInsight} JSON, or {@code null} if the LLM was unavailable. */
    public String getLlmInsight() {
        return llmInsight;
    }

    public void setLlmInsight(String llmInsight) {
        this.llmInsight = llmInsight;
    }

    public Boolean getVerified() {
        return verified;
    }

    public void setVerified(Boolean verified) {
        this.verified = verified;
    }

    public Double getSpeedupFactor() {
        return speedupFactor;
    }

    public void setSpeedupFactor(Double speedupFactor) {
        this.speedupFactor = speedupFactor;
    }

    public Integer getSpeedupAtN() {
        return speedupAtN;
    }

    public void setSpeedupAtN(Integer speedupAtN) {
        this.speedupAtN = speedupAtN;
    }

    public String getClientIp() {
        return clientIp;
    }

    public void setClientIp(String clientIp) {
        this.clientIp = clientIp;
    }

    public String getAlgorithmTypeHint() {
        return algorithmTypeHint;
    }

    public void setAlgorithmTypeHint(String algorithmTypeHint) {
        this.algorithmTypeHint = algorithmTypeHint;
    }

    public int getRetryCount() {
        return retryCount;
    }

    public void setRetryCount(int retryCount) {
        this.retryCount = retryCount;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(Instant createdAt) {
        this.createdAt = createdAt;
    }

    public Instant getStartedAt() {
        return startedAt;
    }

    public void setStartedAt(Instant startedAt) {
        this.startedAt = startedAt;
    }

    public Instant getFinishedAt() {
        return finishedAt;
    }

    public void setFinishedAt(Instant finishedAt) {
        this.finishedAt = finishedAt;
    }
}
