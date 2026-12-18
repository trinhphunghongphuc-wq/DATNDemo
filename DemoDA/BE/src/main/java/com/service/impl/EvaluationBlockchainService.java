package com.service.impl;

import com.blockchain.contract.CertificationBenchmark;
import com.util.HexUtil;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.web3j.crypto.Credentials;
import org.web3j.protocol.Web3j;
import org.web3j.protocol.core.methods.response.TransactionReceipt;
import org.web3j.tx.gas.StaticGasProvider;
import org.web3j.tx.RawTransactionManager;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.web3j.crypto.RawTransaction;
import org.web3j.crypto.TransactionEncoder;
import org.web3j.crypto.Hash;
import org.web3j.utils.Numeric;
import org.web3j.protocol.core.DefaultBlockParameterName;
import org.web3j.protocol.core.Response;
import org.web3j.tx.response.PollingTransactionReceiptProcessor;
import java.nio.charset.StandardCharsets;

@Service
public class EvaluationBlockchainService {

    private final Web3j web3j;
    private final Credentials credentials;
    private final String contractAddress;
    private final BigInteger gasPrice;
    private final BigInteger gasLimit;
    @Value("${blockchain.chain-id:31337}")
    private long configuredChainId;

    public EvaluationBlockchainService(
            Web3j web3j,
            Credentials credentials,
            @Value("${blockchain.benchmark.contract.address}")
            String contractAddress,
            @Value("${blockchain.gas.price}")
            BigInteger gasPrice,
            @Value("${blockchain.gas.limit}")
            BigInteger gasLimit

    ) {
        this.web3j = web3j;
        this.credentials = credentials;
        this.contractAddress = contractAddress;
        this.gasPrice = gasPrice;
        this.gasLimit = gasLimit;

    }

    private CertificationBenchmark loadContract() {
        return CertificationBenchmark.load(
                contractAddress,
                web3j,
                new RawTransactionManager(
                        web3j, credentials, configuredChainId
                ),
                new StaticGasProvider(gasPrice, gasLimit)
        );
    }

    /*
     * Dùng chung cho hai chiến lược:
     *
     * HASH_PER_RECORD:
     * gọi hàm này N lần với N record hash.
     *
     * MERKLE_BATCHING:
     * gọi hàm này một lần với Merkle root.
     */
    public TransactionReceipt certifyCommitment(
            String commitmentHex
    ) throws Exception {
        byte[] commitment = toBytes32(commitmentHex);

        return loadContract()
                .certifyCommitment(commitment)
                .send();
    }

    /*
     * Baseline phụ: gửi trực tiếp JSON lên blockchain.
     */
    public TransactionReceipt certifyData(
            String rawJson
    ) throws Exception {
        if (rawJson == null || rawJson.isBlank()) {
            throw new IllegalArgumentException(
                    "rawJson cannot be blank"
            );
        }

        byte[] data = rawJson.getBytes(StandardCharsets.UTF_8);

        return loadContract()
                .certifyData(data)
                .send();
    }

    // Chỉ bật cho benchmark Sepolia. Các giao dịch anchor dùng cấu hình cũ.
    @Value("${BENCHMARK_TX_WINDOW:1}")
    private int window = 1;
    @Value("${BENCHMARK_MAX_PRICE_WEI:0}")
    private BigInteger maxPrice = BigInteger.ZERO;

    private static final Logger LOG = LoggerFactory.getLogger(EvaluationBlockchainService.class);

    public BigInteger measureGas(List<String> inputs, boolean fullJson, String runId) throws Exception {
        BigInteger total = BigInteger.ZERO;
        if (window == 1 && maxPrice.signum() == 0) {
            for (String input : inputs) {
                TransactionReceipt receipt = fullJson ? certifyData(input) : certifyCommitment(input);
                total = total.add(receipt.getGasUsed());
            }
            return total;
        }
        if (window < 1 || window > 10 || maxPrice.signum() <= 0 || gasPrice.signum() <= 0
                || maxPrice.compareTo(gasPrice) < 0 || configuredChainId != 11155111L
                || !BigInteger.valueOf(configuredChainId).equals(checked(web3j.ethChainId().send()).getChainId())) {
            throw new IllegalArgumentException("Kiểm tra Sepolia, BENCHMARK_TX_WINDOW (1–10) và BENCHMARK_MAX_PRICE_WEI.");
        }
        String code = checked(web3j.ethGetCode(contractAddress, DefaultBlockParameterName.LATEST).send()).getCode();
        if (code == null || code.length() <= 2) {
            throw new IllegalStateException("Không tìm thấy hợp đồng benchmark trên Sepolia.");
        }
        var contract = loadContract();
        var poller = new PollingTransactionReceiptProcessor(web3j, 3000L, 200);
        BigInteger expected = null;
        for (int start = 0; start < inputs.size(); start += window) {
            BigInteger nonce = nonceAt(DefaultBlockParameterName.LATEST);
            if (!nonce.equals(nonceAt(DefaultBlockParameterName.PENDING))
                    || (expected != null && !expected.equals(nonce))) {
                throw new IllegalStateException("Ví còn giao dịch pending hoặc nonce đã thay đổi. Kiểm tra ví trước khi chạy lại.");
            }
            BigInteger price = benchmarkPrice();
            List<String> hashes = new ArrayList<>();
            int end = Math.min(inputs.size(), start + window);
            for (int i = start; i < end; i++) {
                String value = inputs.get(i);
                String data = fullJson
                        ? contract.certifyData(value.getBytes(StandardCharsets.UTF_8)).encodeFunctionCall()
                        : contract.certifyCommitment(toBytes32(value)).encodeFunctionCall();
                // Không chờ biên nhận giữa các lần gửi. Mỗi đầu vào vẫn là một giao dịch riêng.
                var tx = RawTransaction.createTransaction(nonce, price, gasLimit, contractAddress, data);
                byte[] signed = TransactionEncoder.signMessage(tx, configuredChainId, credentials);
                String hash = Numeric.toHexString(Hash.sha3(signed));
                LOG.info("benchmark run={} nonce={} priceWei={} tx={} submitting", runId, nonce, price, hash);
                try {
                    var response = checked(web3j.ethSendRawTransaction(Numeric.toHexString(signed)).send());
                    if (!hash.equalsIgnoreCase(response.getTransactionHash())) {
                        throw new IllegalStateException("RPC trả về mã giao dịch khác dự kiến.");
                    }
                } catch (Exception ex) {
                    throw new IllegalStateException("Dừng gửi tại nonce " + nonce + ", kiểm tra " + hash
                            + " và các giao dịch trước đó trong log " + runId, ex);
                }
                hashes.add(hash);
                nonce = nonce.add(BigInteger.ONE);
            }
            expected = nonce;
            // Cùng một ví nên khi nonce cuối được ghi, các nonce trước cũng đã được xử lý.
            for (int i = hashes.size() - 1; i >= 0; i--) {
                String hash = hashes.get(i);
                TransactionReceipt receipt;
                try {
                    receipt = poller.waitForTransactionReceipt(hash);
                } catch (Exception ex) {
                    throw new IllegalStateException("Chưa lấy được biên nhận " + hash
                            + ". Kiểm tra cả nhóm giao dịch trong log " + runId + " trước khi chạy lại.", ex);
                }
                if (!hash.equalsIgnoreCase(receipt.getTransactionHash()) || !receipt.isStatusOK()
                        || !contractAddress.equalsIgnoreCase(receipt.getTo())) {
                    throw new IllegalStateException("Biên nhận lỗi hoặc giao dịch thất bại: " + hash);
                }
                total = total.add(receipt.getGasUsed());
                LOG.info("benchmark run={} tx={} gasUsed={}", runId, hash, receipt.getGasUsed());
            }
        }
        return total;
    }

    private BigInteger nonceAt(DefaultBlockParameterName block) throws Exception {
        return checked(web3j.ethGetTransactionCount(credentials.getAddress(), block).send()).getTransactionCount();
    }

    private BigInteger benchmarkPrice() throws Exception {
        BigInteger suggested = checked(web3j.ethGasPrice().send()).getGasPrice();
        BigInteger base = checked(web3j.ethGetBlockByNumber(DefaultBlockParameterName.LATEST, false)
                .send()).getBlock().getBaseFeePerGas();
        BigInteger price = suggested.max(base.multiply(BigInteger.TWO).add(gasPrice)).max(gasPrice);
        if (price.compareTo(maxPrice) > 0) {
            throw new IllegalStateException("Giá đề xuất " + price
                    + " wei vượt BENCHMARK_MAX_PRICE_WEI. Dừng trước khi gửi nhóm tiếp theo.");
        }
        return price;
    }

    private static <T extends Response<?>> T checked(T response) {
        if (response.hasError()) {
            throw new IllegalStateException("RPC error " + response.getError().getCode());
        }
        return response;
    }

    private byte[] toBytes32(String hex) {
        if (hex == null || hex.isBlank()) {
            throw new IllegalArgumentException(
                    "Commitment cannot be blank"
            );
        }

        String normalized = hex.startsWith("0x")
                ? hex.substring(2)
                : hex;

        if (!normalized.matches("[0-9a-fA-F]{64}")) {
            throw new IllegalArgumentException(
                    "Commitment must be a 32-byte hexadecimal value"
            );
        }

        return HexUtil.hexToBytes(normalized);
    }

    public String getContractAddress() {
        return contractAddress;
    }
}