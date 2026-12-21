package com.controller;

import com.service.MerkleService;
import org.springframework.http.ResponseEntity;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import com.entity.EvaluationResult;
import com.service.EvaluationService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;
import com.dto.evaluation.BatchStageEvaluationResponse;
import java.util.List;
import com.dto.evaluation.EvaluationCostResponse;
import java.math.BigDecimal;

@RestController
@RequestMapping("/api/admin/evaluations")
@RequiredArgsConstructor
public class EvaluationController {

    private final EvaluationService evaluationService;
    private final MerkleService merkle;
    private final AtomicBoolean proofBusy = new AtomicBoolean();
    private static final int WARMUPS = 20;

    @PostMapping("/jobs")
    public ResponseEntity<?> startJob(@RequestParam("recordCount") int count,
                                      @RequestParam("repetitions") int repeat) {
        try {
            var job = evaluationService.startGasJob(count, repeat);
            return ResponseEntity.accepted().body(job);
        } catch (IllegalArgumentException ex) {
            return ResponseEntity.badRequest().body(Map.of("message", ex.getMessage()));
        } catch (IllegalStateException ex) {
            return ResponseEntity.status(409).body(Map.of("message", ex.getMessage()));
        }
    }

    @PostMapping("/jobs/resume")
    public ResponseEntity<?> resumeJob(@RequestParam("runId") String runId) {
        try {
            return ResponseEntity.accepted().body(evaluationService.resumeGasJob(runId));
        } catch (IllegalStateException ex) {
            return ResponseEntity.status(409).body(Map.of("message", ex.getMessage()));
        }
    }

    @GetMapping("/jobs/current")
    public ResponseEntity<EvaluationService.GasJob> currentJob() {
        return ResponseEntity.ok().cacheControl(org.springframework.http.CacheControl.noStore())
                .body(evaluationService.currentGasJob());
    }

    /*
     * Chạy cùng một bộ dữ liệu qua:
     * 1. HASH_PER_RECORD
     * 2. MERKLE_BATCHING
     */
    @PostMapping("/run")
    public List<EvaluationResult> runEvaluation(
            @RequestParam(defaultValue = "5")
            int recordCount,

            @RequestParam(defaultValue = "5")
            int repetitions
    ) {
        return evaluationService.runComparison(
                recordCount,
                repetitions
        );
    }

    // Đo riêng trên các lá trong bộ nhớ. Không gửi giao dịch hoặc lưu kết quả vào lịch sử gas.
    @PostMapping("/proof-only")
    public ResponseEntity<?> benchmarkProof(
            @RequestParam(name = "sizes", required = false) String sizes,
            @RequestParam(name = "repetitions", required = false) String repetitions) {
        if (sizes == null || sizes.length() > 80 || repetitions == null) {
            throw new IllegalArgumentException("Thiếu hoặc sai thông số đo Merkle Proof.");
        }
        List<Integer> counts;
        int repeat;
        try {
            counts = Arrays.stream(sizes.split(",", -1)).map(String::trim)
                    .map(Integer::valueOf).toList();
            repeat = Integer.parseInt(repetitions);
        } catch (NumberFormatException ex) {
            throw new IllegalArgumentException("Nhập số nguyên, ngăn cách các mức bằng dấu phẩy.");
        }

        // Không cho hai phiên đo cạnh tranh CPU trên cùng một máy chủ.
        if (!proofBusy.compareAndSet(false, true)) {
            return ResponseEntity.status(409).body(Map.of("message", "Máy chủ đang đo Merkle Proof. Vui lòng thử lại sau."));
        }
        try {
            return ResponseEntity.ok(measureProofs(counts, repeat));
        } finally {
            proofBusy.set(false);
        }
    }

    public record Sample(long generationNs, long verificationNs, int proofBytes) {}
    public record Group(int recordCount, int leafIndex, List<Sample> samples) {}
    public record Result(String runId, String startedAt, int warmups, int repetitions,
                         List<Group> groups) {}
    private record Tree(List<String> leaves, String root, int index) {}

    private Result measureProofs(List<Integer> sizes, int repetitions) {
        if (sizes == null || sizes.isEmpty() || sizes.size() > 10
                || sizes.stream().anyMatch(n -> n == null || n < 1 || n > 1000)
                || new HashSet<>(sizes).size() != sizes.size()) {
            throw new IllegalArgumentException("Chọn 1–10 quy mô khác nhau, mỗi mức từ 1 đến 1.000 bản ghi.");
        }
        if (repetitions < 1 || repetitions > 100) {
            throw new IllegalArgumentException("Số lần lặp phải từ 1 đến 100.");
        }

        String startedAt = Instant.now().toString();
        List<Tree> trees = new ArrayList<>();
        List<Group> groups = new ArrayList<>();
        for (int n : sizes) {
            Tree tree = prepare(n);
            trees.add(tree);
            groups.add(new Group(n, tree.index(), new ArrayList<>(repetitions)));
        }

        for (int round = 0; round < WARMUPS; round++) {
            for (Tree tree : trees) measure(tree);
        }
        // Luân chuyển mức chạy đầu tiên để hạn chế ảnh hưởng của thứ tự đo.
        for (int round = 0; round < repetitions; round++) {
            for (int j = 0; j < trees.size(); j++) {
                int i = (round + j) % trees.size();
                groups.get(i).samples().add(measure(trees.get(i)));
            }
        }
        return new Result(UUID.randomUUID().toString(), startedAt, WARMUPS, repetitions, groups);
    }

    private Tree prepare(int n) {
        List<String> leaves = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            String json = String.format(Locale.ROOT,
                    "{\"recordNumber\":%d,\"product\":\"Ca Chua Da Lat\",\"temperature\":%.1f,"
                            + "\"humidity\":%.1f,\"quantity\":\"%dkg\"}",
                    i + 1, 4.0 + i % 7, 70.0 + i % 15, 10 + i);
            leaves.add(merkle.hashRecord(json, merkle.generateSalt()));
        }
        return new Tree(leaves, merkle.buildMerkleRoot(leaves), n / 2);
    }

    private Sample measure(Tree tree) {
        List<String> leaves = tree.leaves();
        int index = tree.index();
        String leaf = leaves.get(index);
        String root = tree.root();
        long start = System.nanoTime();
        List<String> proof = merkle.generateProof(leaves, index);
        long split = System.nanoTime();
        boolean valid = merkle.verifyProof(leaf, proof, root, index);
        long end = System.nanoTime();
        if (!valid || proof.size() != 32 - Integer.numberOfLeadingZeros(leaves.size() - 1)) {
            throw new IllegalStateException("Bằng chứng Merkle không hợp lệ.");
        }
        return new Sample(split - start, end - split, proof.size() * 32);
    }

    @GetMapping
    public List<EvaluationResult> getAllResults() {
        return evaluationService.getAllResults();
    }

    @GetMapping("/{runId}")
    public List<EvaluationResult> getResultsByRunId(
            @PathVariable String runId
    ) {
        return evaluationService.getResultsByRunId(runId);
    }

    @GetMapping("/batches/{batchId}/stage-model")
    public BatchStageEvaluationResponse evaluateBatchStageModel(
            @PathVariable Long batchId
    ) {
        return evaluationService
                .evaluateBatchStageModel(batchId);
    }

    @GetMapping("/{runId}/samples")
    public List<EvaluationResult> getSamplesByRunId(
            @PathVariable String runId
    ) {
        return evaluationService.getSamplesByRunId(runId);
    }

    @GetMapping("/{runId}/cost")
    public List<EvaluationCostResponse> estimateRunCosts(
            @PathVariable String runId,

            @RequestParam
            BigDecimal l1GasPriceGwei,

            @RequestParam
            BigDecimal l2GasPriceGwei,

            @RequestParam
            BigDecimal ethPriceUsd
    ) {
        return evaluationService.estimateRunCosts(
                runId,
                l1GasPriceGwei,
                l2GasPriceGwei,
                ethPriceUsd
        );
    }
}