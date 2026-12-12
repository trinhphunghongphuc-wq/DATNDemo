package com.dto.batch;



import com.dto.record.ProducerStorageRequirementRequest;
import com.dto.record.RecordRequest;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import lombok.Data;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import lombok.Setter;

import java.time.LocalDate;
import java.util.List;
@Getter
@Setter
@Data
@RequiredArgsConstructor
public class BatchRequest {
    private ProducerStorageRequirementRequest storageRequirement;
    @NotBlank
    private String name;

    @NotEmpty
    private List<RecordRequest> records;

    private LocalDate expiryDate;

    @NotNull(message = "Vui lòng chọn đơn vị vận chuyển.")
    @Positive(message = "Mã đơn vị vận chuyển không hợp lệ.")
    private Long distributorId;

    @NotNull(message = "Vui lòng chọn đơn vị bán lẻ nhận hàng.")
    @Positive(message = "Mã đơn vị bán lẻ không hợp lệ.")
    private Long retailerId;

    private Long productCategoryId;
    private Double totalWeight;
}
