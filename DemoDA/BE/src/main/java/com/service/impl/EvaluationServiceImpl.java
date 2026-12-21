package com.service.impl;

import com.dto.evaluation.BatchStageEvaluationResponse;
import com.dto.evaluation.EvaluationCostResponse;
import com.entity.EvaluationResult;
import com.entity.StageAnchorTransaction;
import com.enums.EvaluationModel;
import com.repository.EvaluationResultRepository;
import com.repository.RecordRepository;
import com.service.EvaluationService;
import com.service.MerkleService;
import org.springframework.stereotype.Service;
import java.util.concurrent.atomic.AtomicBoolean;
import com.entity.Record;
import com.entity.StageAnchorTransaction;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import com.repository.RecordRepository;
import com.repository.StageAnchorTransactionRepository;


@Service
public class EvaluationServiceImpl implements EvaluationService {

    /*
     * certifyCommitment(bytes32):
     * 4 byte function selector + 32 byte commitment.
     */
    private static final long COMMITMENT_CALL_BYTES = 36L;

    private static final int WARM_UP_ITERATIONS = 10;

    private final EvaluationResultRepository evaluationResultRepository;
    private final EvaluationBlockchainService evaluationBlockchainService;
    private final MerkleService merkleService;
    private final RecordRepository recordRepository;
    private final StageAnchorTransactionRepository
            stageAnchorTransactionRepository;

    private static final BigDecimal GWEI_PER_ETH =
            new BigDecimal("1000000000");

    public EvaluationServiceImpl(
            EvaluationResultRepository evaluationResultRepository,
            EvaluationBlockchainService evaluationBlockchainService,
            MerkleService merkleService, RecordRepository recordRepository, StageAnchorTransactionRepository stageAnchorTransactionRepository
    ) {
        this.evaluationResultRepository =
                evaluationResultRepository;
        this.evaluationBlockchainService =
                evaluationBlockchainService;
        this.merkleService = merkleService;
        this.recordRepository = recordRepository;
        this.stageAnchorTransactionRepository = stageAnchorTransactionRepository;
    }

    private final AtomicBoolean evaluationRunning = new AtomicBoolean();

    private static final org.slf4j.Logger LOG =
            org.slf4j.LoggerFactory.getLogger(EvaluationServiceImpl.class);
    private final java.util.concurrent.ExecutorService worker =
            java.util.concurrent.Executors.newSingleThreadExecutor(r -> new Thread(r, "gas-benchmark"));
    private volatile GasJob current = new GasJob(null, "IDLE", 0, 0, 0);

    @org.springframework.beans.factory.annotation.Autowired
    private GasJournal journal;

    @jakarta.annotation.PreDestroy
    public void stopWorker() {
        worker.shutdown();
    }

    @Override
    public GasJob currentGasJob() {
        return evaluationBlockchainService.resumable() ? journal.status() : current;
    }

    // Hai API dùng chung khóa vì mọi giao dịch đều dùng cùng ví.
    private GasJournal.Claim reserve(int count, int repeat, GasJob previous) {
        validateRecordCount(count);
        validateRepetitions(repeat);
        if (!evaluationRunning.compareAndSet(false, true)) {
            throw new IllegalStateException("Đã có lượt đo gas đang chạy.");
        }
        try {
            GasJob next = new GasJob(previous == null ? UUID.randomUUID().toString() : previous.runId(),
                    "RUNNING", count, repeat, previous == null ? 0 : previous.completed());
            GasJournal.Claim claim = evaluationBlockchainService.resumable()
                    ? journal.claim(next, previous != null) : new GasJournal.Claim(next,null);
            current = next;
            return claim;
        } catch (RuntimeException ex) {
            evaluationRunning.set(false);
            throw ex;
        }
    }

    @Override
    public GasJob startGasJob(int count, int repeat) {
        return submit(reserve(count, repeat, null));
    }

    @Override
    public GasJob resumeGasJob(String runId) {
        GasJob old = currentGasJob();
        if (!evaluationBlockchainService.resumable() || !"FAILED".equals(old.state())
                || !runId.equals(old.runId()))
            throw new IllegalStateException("Không có lần đo Sepolia phù hợp để tiếp tục.");
        return submit(reserve(old.recordCount(),old.repetitions(),old));
    }

    private GasJob submit(GasJournal.Claim claim) {
        GasJob job = claim.job();
        try {
            worker.execute(() -> {
                try {
                    executeJob(claim);
                } catch (RuntimeException ex) {
                    LOG.error("benchmark run={} failed", job.runId(), ex);
                }
            });
        } catch (java.util.concurrent.RejectedExecutionException ex) {
            current = new GasJob(job.runId(), "FAILED", job.recordCount(), job.repetitions(), job.completed());
            try {
                if (claim.owner()!=null) journal.failed(claim);
            } finally {
                evaluationRunning.set(false);
            }
            throw new IllegalStateException("Máy chủ đang dừng, chưa gửi giao dịch.");
        }
        return job;
    }

    private List<EvaluationResult> executeJob(GasJournal.Claim claim) {
        GasJob job = claim.job();
        if (claim.owner()!=null) journal.enter(claim);
        boolean saved = false;
        try {
            var results = runExclusive(job.recordCount(), job.repetitions(), job.runId());
            saved = true;
            return results;
        } finally {
            if (claim.owner()!=null) {
                journal.leave();
                if (!saved) {
                    try { journal.failed(claim); }
                    catch (RuntimeException e) { LOG.error("Không cập nhật được trạng thái lần đo",e); }
                }
            }
            current = new GasJob(job.runId(), saved ? "COMPLETED" : "FAILED",
                    job.recordCount(), job.repetitions(), current.completed());
            evaluationRunning.set(false);
        }
    }

    @Override
    public List<EvaluationResult> runComparison(int recordCount, int repetitions) {
        GasJournal.Claim claim;
        try {
            claim = reserve(recordCount, repetitions, null);
        } catch (IllegalStateException ex) {
            throw new IllegalArgumentException(ex.getMessage(), ex);
        }
        return executeJob(claim);
    }

    private List<EvaluationResult> runExclusive(int recordCount, int repetitions, String runId) {
        // Cùng dữ liệu và salt cho cả ba mô hình trong một run.
        var savedInputs = journal.inputs(generateSampleRecords(recordCount),generateSalts(recordCount));
        List<String> rawRecords = savedInputs.records();
        List<String> salts = savedInputs.salts();

        long offChainBytes = rawRecords.stream()
                .mapToLong(value ->
                        value.getBytes(StandardCharsets.UTF_8).length
                )
                .sum();

        // Warm-up chỉ tính toán local, không gửi transaction.
        warmUp(rawRecords, salts);

        List<EvaluationResult> fullMeasurements = new ArrayList<>();
        List<EvaluationResult> hashMeasurements = new ArrayList<>();
        List<EvaluationResult> merkleMeasurements = new ArrayList<>();
        List<EvaluationResult> allSamples = new ArrayList<>();

        try {
            int completed = journal.completedRounds();
            if (completed > 0) {
                var previous = getSamplesByRunId(runId);
                var seen = new java.util.HashSet<String>();
                for (EvaluationResult sample : previous) {
                    int index = sample.getSampleIndex();
                    if (index < 1 || index > completed || sample.getRecordCount() != recordCount
                            || !seen.add(index + ":" + sample.getEvaluationModel())) {
                        throw new IllegalStateException("Dữ liệu đã lưu không khớp lần đo.");
                    }
                    switch (sample.getEvaluationModel()) {
                        case FULL_ON_CHAIN -> fullMeasurements.add(sample);
                        case HASH_PER_RECORD -> hashMeasurements.add(sample);
                        case MERKLE_BATCHING -> merkleMeasurements.add(sample);
                    }
                }
                if (fullMeasurements.size() != completed || hashMeasurements.size() != completed
                        || merkleMeasurements.size() != completed) {
                    throw new IllegalStateException("Thiếu mẫu đã lưu. Dừng trước khi gửi giao dịch.");
                }
            }
            for (int iteration = completed; iteration < repetitions; iteration++) {
                int sampleIndex = iteration + 1;

                EvaluationResult hashResult;
                EvaluationResult merkleResult;

                // Luân phiên thứ tự hai mô hình để giảm thiên lệch thứ tự chạy.
                if (iteration % 2 == 0) {
                    hashResult = evaluateHashPerRecord(
                            runId, rawRecords, salts, offChainBytes
                    );
                    merkleResult = evaluateMerkleBatching(
                            runId, rawRecords, salts, offChainBytes
                    );
                } else {
                    merkleResult = evaluateMerkleBatching(
                            runId, rawRecords, salts, offChainBytes
                    );
                    hashResult = evaluateHashPerRecord(
                            runId, rawRecords, salts, offChainBytes
                    );
                }

                EvaluationResult fullResult = evaluateFullOnChain(
                        runId, rawRecords
                );

                hashResult.setSampleIndex(sampleIndex);
                merkleResult.setSampleIndex(sampleIndex);
                fullResult.setSampleIndex(sampleIndex);

                hashMeasurements.add(hashResult);
                merkleMeasurements.add(merkleResult);
                fullMeasurements.add(fullResult);

                var samples = List.of(hashResult, merkleResult, fullResult);
                if (journal.active()) {
                    journal.round(sampleIndex, () -> evaluationResultRepository.saveAll(samples));
                } else {
                    allSamples.addAll(samples);
                }
                current = new GasJob(runId, "RUNNING", recordCount, repetitions, sampleIndex);
                LOG.info("benchmark run={} completed={}/{}", runId, sampleIndex, repetitions);
            }

            EvaluationResult fullAverage = averageMeasurements(
                    runId,
                    EvaluationModel.FULL_ON_CHAIN,
                    fullMeasurements,
                    repetitions
            );

            EvaluationResult hashAverage = averageMeasurements(
                    runId,
                    EvaluationModel.HASH_PER_RECORD,
                    hashMeasurements,
                    repetitions
            );

            EvaluationResult merkleAverage = averageMeasurements(
                    runId,
                    EvaluationModel.MERKLE_BATCHING,
                    merkleMeasurements,
                    repetitions
            );

            // sampleIndex của ba dòng trung bình giữ null.
            allSamples.add(fullAverage);
            allSamples.add(hashAverage);
            allSamples.add(merkleAverage);

            journal.finish(() -> evaluationResultRepository.saveAll(allSamples));

            // Giữ response cũ: FE vẫn nhận đúng ba dòng trung bình.
            return List.of(fullAverage, hashAverage, merkleAverage);
        } catch (Exception exception) {
            throw new RuntimeException(
                    "Cannot run blockchain evaluation: "
                            + exception.getMessage(),
                    exception
            );
        }
    }

    /*
     * Warm-up giúp giảm ảnh hưởng của class loading và JIT compiler.
     * Cả Hash và Merkle đều dùng cùng dữ liệu trong warm-up.
     */
    private void warmUp(
            List<String> rawRecords,
            List<String> salts
    ) {
        int targetIndex = rawRecords.size() / 2;

        for (int i = 0;
             i < WARM_UP_ITERATIONS;
             i++) {

            List<String> hashes =
                    hashRecords(rawRecords, salts);

            String root =
                    merkleService.buildMerkleRoot(hashes);

            List<String> proof =
                    merkleService.generateProof(
                            hashes,
                            targetIndex
                    );

            boolean valid = merkleService.verifyProof(
                    hashes.get(targetIndex),
                    proof,
                    root,
                    targetIndex
            );

            if (!valid) {
                throw new IllegalStateException(
                        "Merkle warm-up verification failed"
                );
            }
        }
    }

    /*
     * Baseline phụ:
     * mỗi JSON được gửi nguyên văn trong một transaction.
     */
    private EvaluationResult evaluateFullOnChain(
            String runId,
            List<String> rawRecords
    ) throws Exception {

        BigInteger totalGasUsed = evaluationBlockchainService.measureGas(rawRecords, true, runId);
        long calldataBytes = 0L;

        for (String rawJson : rawRecords) {
            calldataBytes +=
                    calculateDynamicBytesCallSize(rawJson);
        }

        return EvaluationResult.builder()
                .runId(runId)
                .evaluationModel(
                        EvaluationModel.FULL_ON_CHAIN
                )
                .recordCount(rawRecords.size())
                .repetitions(1)
                .transactionCount(rawRecords.size())
                .totalGasUsed(totalGasUsed)
                .onChainBytes(calldataBytes)

                /*
                 * Baseline giả định toàn bộ JSON được công bố on-chain.
                 * Vì vậy không tính dung lượng kho off-chain.
                 */
                .offChainBytes(0L)

                /*
                 * Full on-chain không tạo hash, cây Merkle hoặc proof.
                 * Baseline này tập trung vào gas và calldata.
                 */
                .generationTimeNs(0L)
                .proofGenerationTimeNs(0L)
                .verificationTimeNs(0L)
                .proofSizeBytes(0)
                .build();
    }

    /*
     * HASH_PER_RECORD:
     * mỗi record được hash và gửi bằng một transaction riêng.
     */
    private EvaluationResult evaluateHashPerRecord(
            String runId,
            List<String> rawRecords,
            List<String> salts,
            long offChainBytes
    ) throws Exception {

        long generationStart = System.nanoTime();

        List<String> leafHashes =
                hashRecords(rawRecords, salts);

        long generationTime =
                System.nanoTime() - generationStart;

        BigInteger totalGasUsed = evaluationBlockchainService.measureGas(leafHashes, false, runId);

        int targetIndex = rawRecords.size() / 2;

        long verificationStart = System.nanoTime();

        String recalculatedHash = merkleService.hashRecord(
                rawRecords.get(targetIndex),
                salts.get(targetIndex)
        );

        boolean valid = recalculatedHash.equals(
                leafHashes.get(targetIndex)
        );

        long verificationTime =
                System.nanoTime() - verificationStart;

        if (!valid) {
            throw new IllegalStateException(
                    "Hash-per-record verification failed"
            );
        }

        return EvaluationResult.builder()
                .runId(runId)
                .evaluationModel(
                        EvaluationModel.HASH_PER_RECORD
                )
                .recordCount(rawRecords.size())
                .repetitions(1)
                .transactionCount(rawRecords.size())
                .totalGasUsed(totalGasUsed)
                .onChainBytes(
                        COMMITMENT_CALL_BYTES
                                * rawRecords.size()
                )
                .offChainBytes(offChainBytes)
                .generationTimeNs(generationTime)
                .proofGenerationTimeNs(0L)
                .verificationTimeNs(verificationTime)
                .proofSizeBytes(0)
                .build();
    }

    /*
     * MERKLE_BATCHING:
     * nhiều record được gom thành một Merkle root
     * và chỉ cần một blockchain transaction.
     */
    private EvaluationResult evaluateMerkleBatching(
            String runId,
            List<String> rawRecords,
            List<String> salts,
            long offChainBytes
    ) throws Exception {

        long generationStart = System.nanoTime();

        List<String> leafHashes =
                hashRecords(rawRecords, salts);

        String merkleRoot =
                merkleService.buildMerkleRoot(leafHashes);

        long generationTime =
                System.nanoTime() - generationStart;

        BigInteger merkleGas = evaluationBlockchainService.measureGas(List.of(merkleRoot), false, runId);

        int targetIndex = rawRecords.size() / 2;

        long proofStart = System.nanoTime();

        List<String> proof =
                merkleService.generateProof(
                        leafHashes,
                        targetIndex
                );

        long proofGenerationTime =
                System.nanoTime() - proofStart;

        long verificationStart = System.nanoTime();

        boolean valid = merkleService.verifyProof(
                leafHashes.get(targetIndex),
                proof,
                merkleRoot,
                targetIndex
        );

        long verificationTime =
                System.nanoTime() - verificationStart;

        if (!valid) {
            throw new IllegalStateException(
                    "Merkle proof verification failed"
            );
        }

        return EvaluationResult.builder()
                .runId(runId)
                .evaluationModel(
                        EvaluationModel.MERKLE_BATCHING
                )
                .recordCount(rawRecords.size())
                .repetitions(1)
                .transactionCount(1)
                .totalGasUsed(merkleGas)
                .onChainBytes(COMMITMENT_CALL_BYTES)
                .offChainBytes(offChainBytes)
                .generationTimeNs(generationTime)
                .proofGenerationTimeNs(
                        proofGenerationTime
                )
                .verificationTimeNs(verificationTime)
                .proofSizeBytes(proof.size() * 32)
                .build();
    }

    /*
     * Tính kết quả trung bình từ nhiều lần chạy cùng chiến lược.
     */
    private EvaluationResult averageMeasurements(
            String runId,
            EvaluationModel model,
            List<EvaluationResult> measurements,
            int repetitions
    ) {
        if (measurements.isEmpty()) {
            throw new IllegalArgumentException(
                    "Measurements cannot be empty"
            );
        }

        EvaluationResult first = measurements.get(0);

        BigInteger gasSum = measurements.stream()
                .map(EvaluationResult::getTotalGasUsed)
                .reduce(
                        BigInteger.ZERO,
                        BigInteger::add
                );

        long generationTimeSum = measurements.stream()
                .mapToLong(
                        EvaluationResult::getGenerationTimeNs
                )
                .sum();

        long proofTimeSum = measurements.stream()
                .mapToLong(
                        EvaluationResult::
                                getProofGenerationTimeNs
                )
                .sum();

        long verificationTimeSum = measurements.stream()
                .mapToLong(
                        EvaluationResult::getVerificationTimeNs
                )
                .sum();

        return EvaluationResult.builder()
                .runId(runId)
                .evaluationModel(model)
                .recordCount(first.getRecordCount())
                .repetitions(repetitions)

                /*
                 * Số transaction cần trong một lần thử nghiệm,
                 * không nhân với số repetitions.
                 */
                .transactionCount(
                        first.getTransactionCount()
                )

                /*
                 * Tổng gas trung bình của một lần chạy chiến lược.
                 */
                .totalGasUsed(
                        gasSum.divide(
                                BigInteger.valueOf(repetitions)
                        )
                )
                .onChainBytes(first.getOnChainBytes())
                .offChainBytes(first.getOffChainBytes())
                .generationTimeNs(
                        generationTimeSum / repetitions
                )
                .proofGenerationTimeNs(
                        proofTimeSum / repetitions
                )
                .verificationTimeNs(
                        verificationTimeSum / repetitions
                )
                .proofSizeBytes(first.getProofSizeBytes())
                .build();
    }

    /*
     * Kích thước ABI calldata của certifyData(bytes):
     *
     * 4 byte: function selector.
     * 32 byte: offset.
     * 32 byte: độ dài.
     * N byte: nội dung JSON được padding thành bội số của 32.
     */
    private long calculateDynamicBytesCallSize(
            String rawJson
    ) {
        int dataLength = rawJson
                .getBytes(StandardCharsets.UTF_8)
                .length;

        long paddedDataLength =
                ((dataLength + 31L) / 32L) * 32L;

        return 4L
                + 32L
                + 32L
                + paddedDataLength;
    }

    private List<String> hashRecords(
            List<String> rawRecords,
            List<String> salts
    ) {
        List<String> hashes =
                new ArrayList<>(rawRecords.size());

        for (int i = 0;
             i < rawRecords.size();
             i++) {

            hashes.add(
                    merkleService.hashRecord(
                            rawRecords.get(i),
                            salts.get(i)
                    )
            );
        }

        return hashes;
    }

    private List<String> generateSalts(
            int recordCount
    ) {
        List<String> salts =
                new ArrayList<>(recordCount);

        for (int i = 0;
             i < recordCount;
             i++) {

            salts.add(
                    merkleService.generateSalt()
            );
        }

        return salts;
    }

    private List<String> generateSampleRecords(
            int recordCount
    ) {
        List<String> records =
                new ArrayList<>(recordCount);

        for (int i = 0;
             i < recordCount;
             i++) {

            records.add(
                    """
                    {
                      "recordNumber": %d,
                      "product": "Ca Chua Da Lat",
                      "temperature": %.1f,
                      "humidity": %.1f,
                      "quantity": "%dkg"
                    }
                    """.formatted(
                            i + 1,
                            4.0 + (i % 7),
                            70.0 + (i % 15),
                            10 + i
                    )
            );
        }

        return records;
    }

    private void validateRecordCount(
            int recordCount
    ) {
        if (recordCount < 1 ||
                recordCount > 1000) {

            throw new IllegalArgumentException(
                    "recordCount must be between 1 and 1000"
            );
        }
    }

    private void validateRepetitions(
            int repetitions
    ) {
        if (repetitions < 1 ||
                repetitions > 100) {

            throw new IllegalArgumentException(
                    "repetitions must be between 1 and 100"
            );
        }
    }

    @Override
    public List<EvaluationResult> getResultsByRunId(String runId) {
        return evaluationResultRepository
                .findByRunIdAndSampleIndexIsNullOrderByEvaluationModelAsc(runId);
    }

    @Override
    public List<EvaluationResult> getAllResults() {
        return evaluationResultRepository
                .findAllBySampleIndexIsNullOrderByCreatedAtDesc();
    }

    @Override
    public BatchStageEvaluationResponse evaluateBatchStageModel(
            Long batchId
    ) {
        List<Record> records =
                recordRepository.findByBatchId(batchId);

        if (records.isEmpty()) {
            throw new IllegalArgumentException(
                    "Batch has no records or does not exist: "
                            + batchId
            );
        }

        int totalRecords = records.size();

        int stagesWithRecords = (int) records.stream()
                .map(Record::getRecordStage)
                .filter(Objects::nonNull)
                .distinct()
                .count();

        List<StageAnchorTransaction> anchors =
                stageAnchorTransactionRepository
                        .findByBatch_IdOrderByRecordStageAsc(
                                batchId
                        );

        BigInteger actualStageGasUsed = anchors.stream()
                .map(StageAnchorTransaction::getGasUsed)
                .filter(Objects::nonNull)
                .reduce(
                        BigInteger.ZERO,
                        BigInteger::add
                );

        double transactionReductionPercent =
                totalRecords == 0
                        ? 0.0
                        : (
                        1.0
                                - (
                                (double) stagesWithRecords
                                        / totalRecords
                        )
                ) * 100.0;

        return BatchStageEvaluationResponse.builder()
                .batchId(batchId)
                .totalRecords(totalRecords)
                .stagesWithRecords(stagesWithRecords)
                .hashPerRecordTransactions(totalRecords)
                .stageMerkleTransactions(stagesWithRecords)
                .anchoredStages(anchors.size())
                .actualStageGasUsed(actualStageGasUsed)
                .transactionReductionPercent(
                        transactionReductionPercent
                )
                .fullyAnchored(
                        anchors.size() == stagesWithRecords
                )
                .build();
    }

    @Override
    public List<EvaluationCostResponse> estimateRunCosts(
            String runId,
            BigDecimal l1GasPriceGwei,
            BigDecimal l2GasPriceGwei,
            BigDecimal ethPriceUsd
    ) {
        validateCostParameters(
                l1GasPriceGwei,
                l2GasPriceGwei,
                ethPriceUsd
        );

        List<EvaluationResult> results =
                evaluationResultRepository
                        .findByRunIdAndSampleIndexIsNullOrderByEvaluationModelAsc(runId);

        if (results.isEmpty()) {
            throw new IllegalArgumentException(
                    "Evaluation run not found: " + runId
            );
        }

        return results.stream()
                .map(result ->
                        buildCostResponse(
                                result,
                                l1GasPriceGwei,
                                l2GasPriceGwei,
                                ethPriceUsd
                        )
                )
                .toList();
    }

    @Override
    public List<EvaluationResult> getSamplesByRunId(String runId) {
        return evaluationResultRepository
                .findByRunIdAndSampleIndexIsNotNullOrderBySampleIndexAscEvaluationModelAsc(
                        runId
                );
    }


    private EvaluationCostResponse buildCostResponse(
            EvaluationResult result,
            BigDecimal l1GasPriceGwei,
            BigDecimal l2GasPriceGwei,
            BigDecimal ethPriceUsd
    ) {
        BigDecimal l1CostEth = calculateCostEth(
                result.getTotalGasUsed(),
                l1GasPriceGwei
        );

        BigDecimal l2CostEth = calculateCostEth(
                result.getTotalGasUsed(),
                l2GasPriceGwei
        );

        BigDecimal l1CostUsd = l1CostEth
                .multiply(ethPriceUsd)
                .setScale(6, RoundingMode.HALF_UP);

        BigDecimal l2CostUsd = l2CostEth
                .multiply(ethPriceUsd)
                .setScale(6, RoundingMode.HALF_UP);

        return EvaluationCostResponse.builder()
                .runId(result.getRunId())
                .evaluationModel(
                        result.getEvaluationModel()
                )
                .recordCount(result.getRecordCount())
                .transactionCount(
                        result.getTransactionCount()
                )
                .totalGasUsed(result.getTotalGasUsed())
                .l1GasPriceGwei(l1GasPriceGwei)
                .l1CostEth(l1CostEth)
                .l1CostUsd(l1CostUsd)
                .l2GasPriceGwei(l2GasPriceGwei)
                .l2ExecutionCostEth(l2CostEth)
                .l2ExecutionCostUsd(l2CostUsd)
                .ethPriceUsd(ethPriceUsd)
                .note(
                        "L2 value estimates execution fee only; "
                                + "rollup L1 data fee is not included."
                )
                .build();
    }

    private BigDecimal calculateCostEth(
            BigInteger gasUsed,
            BigDecimal gasPriceGwei
    ) {
        return new BigDecimal(gasUsed)
                .multiply(gasPriceGwei)
                .divide(
                        GWEI_PER_ETH,
                        18,
                        RoundingMode.HALF_UP
                );
    }

    private void validateCostParameters(
            BigDecimal l1GasPriceGwei,
            BigDecimal l2GasPriceGwei,
            BigDecimal ethPriceUsd
    ) {
        if (l1GasPriceGwei == null ||
                l1GasPriceGwei.signum() < 0) {
            throw new IllegalArgumentException(
                    "l1GasPriceGwei must be non-negative"
            );
        }

        if (l2GasPriceGwei == null ||
                l2GasPriceGwei.signum() < 0) {
            throw new IllegalArgumentException(
                    "l2GasPriceGwei must be non-negative"
            );
        }

        if (ethPriceUsd == null ||
                ethPriceUsd.signum() < 0) {
            throw new IllegalArgumentException(
                    "ethPriceUsd must be non-negative"
            );
        }
    }
}