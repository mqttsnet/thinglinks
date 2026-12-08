package com.mqttsnet.thinglinks.msg.vo.save;

import com.mqttsnet.thinglinks.msg.vo.update.DefInterfacePropertyUpdateVO;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.NoArgsConstructor;
import lombok.ToString;
import lombok.experimental.Accessors;

import java.io.Serial;
import java.io.Serializable;
import java.util.List;

/**
 * <p>
 * 表单保存方法VO
 * 接口属性
 * </p>
 *
 * @author mqttsnet
 * @date 2022-07-04 15:51:37
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@ToString(callSuper = true)
@Accessors(chain = true)
@EqualsAndHashCode
@Builder
@Schema(title = "DefInterfacePropertyBatchSaveVO", description = "接口属性")
public class DefInterfacePropertyBatchSaveVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;
    private List<@Valid DefInterfacePropertySaveVO> insertRecords;
    private List<@Valid DefInterfacePropertyUpdateVO> updateRecords;
    private List<@Valid DefInterfacePropertyUpdateVO> removeRecords;
    private List<@Valid DefInterfacePropertyUpdateVO> pendingRecords;
}
