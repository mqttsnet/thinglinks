package com.mqttsnet.thinglinks.ai.tool.iot.device;

import cn.hutool.core.util.StrUtil;
import com.mqttsnet.basic.base.R;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.basic.utils.ArgumentAssert;
import com.mqttsnet.thinglinks.ai.tool.ToolErrors;
import com.mqttsnet.thinglinks.ai.vo.result.CommandDefinitionResultVO;
import com.mqttsnet.thinglinks.link.facade.ProductMcpFacade;
import com.mqttsnet.thinglinks.product.vo.param.ProductParamVO;
import com.mqttsnet.thinglinks.productcommand.vo.param.ProductCommandParamVO;
import com.mqttsnet.thinglinks.productcommandrequest.vo.param.ProductCommandRequestParamVO;
import com.mqttsnet.thinglinks.productcommandresponse.vo.param.ProductCommandResponseParamVO;
import com.mqttsnet.thinglinks.productservice.vo.param.ProductServiceParamVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * 单条下发命令的参数规格。取数走 {@link ProductMcpFacade#getThingModel}，与 {@code get_thing_model} 同一份数据。
 *
 * <p><b>补的是「能下发什么」里最后一环。</b>{@code get_device_command_history} 回答"下发过什么"，
 * {@code get_thing_model} 回答"有哪些命令"，但都到命令名为止——
 * 看到一条命令下发失败时，模型没法判断参数该怎么填、取值范围是多少。
 *
 * <p>不并进物模型是有意的：物模型返回已经上千 token，把每条命令的参数全展开会翻几倍，
 * 而排查时通常只关心其中一条。
 *
 * <p><b>本工具不下发命令，只读定义。</b>平台的 MCP 面全部只读，
 * 拿到参数规格后请把下发动作交给用户在控制台执行。
 *
 * @author mqttsnet
 * @date 2026-08-19
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class CommandDefinitionTool {

    private final ProductMcpFacade productMcpFacade;

    /**
     * @param productIdentification 产品标识
     * @param commandCode           命令编码
     * @param serviceCode           服务编码，命令编码在产品内唯一时可省
     */
    public CommandDefinitionResultVO getCommandDefinition(String productIdentification, String commandCode,
                                                         String serviceCode) {
        Long tenantId = ContextUtil.getTenantId();
        ArgumentAssert.notNull(tenantId, "无法获取当前租户");
        ArgumentAssert.notEmpty(productIdentification, "产品标识不能为空");
        ArgumentAssert.notEmpty(commandCode, "命令编码不能为空，可先用 get_thing_model 看该产品有哪些命令");

        R<ProductParamVO> result = productMcpFacade.getThingModel(productIdentification);
        if (result.getCode() == R.TIMEOUT_CODE) {
            throw ToolErrors.downstreamUnavailable("产品服务");
        }
        ProductParamVO product = result.getData();
        if (product == null) {
            throw BizException.wrap(StrUtil.isNotBlank(result.getMsg())
                    ? result.getMsg()
                    : "未找到产品 " + productIdentification + "，请确认产品标识是否正确");
        }

        List<ProductServiceParamVO> services = Optional.ofNullable(product.getServices())
                .orElseGet(Collections::emptyList).stream()
                .filter(Objects::nonNull)
                .filter(service -> StrUtil.isBlank(serviceCode)
                        || StrUtil.equals(serviceCode, service.getServiceCode()))
                .toList();
        if (services.isEmpty()) {
            throw BizException.wrap("产品 " + productIdentification + " 下没有服务 " + serviceCode
                    + "。可选服务: " + describeServices(product) + "。若无法确定用户要看哪一个，请先向用户确认");
        }

        // 命令编码在同一产品内通常唯一；跨服务重名时把命中的服务一并报出来让调用方指定，
        // 静默取第一个会返回另一个服务的参数规格，而结构完全正常、看不出取错了
        List<Matched> matched = services.stream()
                .flatMap(service -> Optional.ofNullable(service.getCommands())
                        .orElseGet(Collections::emptyList).stream()
                        .filter(Objects::nonNull)
                        .filter(command -> StrUtil.equals(commandCode, command.getCommandCode()))
                        .map(command -> new Matched(service, command)))
                .toList();
        if (matched.isEmpty()) {
            throw BizException.wrap("没有找到命令 " + commandCode
                    + "。该产品的命令清单请用 get_thing_model 查看，本工具只负责展开其中一条的参数");
        }
        if (matched.size() > 1) {
            String owners = matched.stream()
                    .map(item -> item.service().getServiceCode())
                    .distinct()
                    .reduce((left, right) -> left + ", " + right)
                    .orElse("");
            throw BizException.wrap("命令 " + commandCode + " 在多个服务下都有定义（" + owners
                    + "），请带上 serviceCode 指明要看哪一个");
        }

        Matched hit = matched.get(0);
        List<CommandDefinitionResultVO.Parameter> requests =
                Optional.ofNullable(hit.command().getRequests()).orElseGet(Collections::emptyList).stream()
                        .map(CommandDefinitionTool::toRequestParameter)
                        .toList();
        List<CommandDefinitionResultVO.Parameter> responses =
                Optional.ofNullable(hit.command().getResponses()).orElseGet(Collections::emptyList).stream()
                        .map(CommandDefinitionTool::toResponseParameter)
                        .toList();

        log.info("[ai-mcp] getCommandDefinition tenantId={} productIdentification={} serviceCode={} commandCode={} requests={} responses={}",
                tenantId, productIdentification, hit.service().getServiceCode(), commandCode, requests.size(), responses.size());

        return CommandDefinitionResultVO.builder()
                .productIdentification(productIdentification)
                .serviceCode(hit.service().getServiceCode())
                .serviceName(hit.service().getServiceName())
                .commandCode(hit.command().getCommandCode())
                .commandName(hit.command().getCommandName())
                .description(hit.command().getDescription())
                .requests(requests)
                .responses(responses)
                .build();
    }

    private static String describeServices(ProductParamVO product) {
        return Optional.ofNullable(product.getServices()).orElseGet(Collections::emptyList).stream()
                .filter(Objects::nonNull)
                .filter(service -> StrUtil.isNotBlank(service.getServiceCode()))
                .map(service -> StrUtil.isBlank(service.getServiceName())
                        ? service.getServiceCode()
                        : service.getServiceCode() + "(" + service.getServiceName() + ")")
                .reduce((left, right) -> left + ", " + right)
                .orElse("无");
    }

    private static CommandDefinitionResultVO.Parameter toRequestParameter(ProductCommandRequestParamVO source) {
        return CommandDefinitionResultVO.Parameter.builder()
                .parameterCode(source.getParameterCode())
                .parameterName(source.getParameterName())
                .parameterDescription(source.getParameterDescription())
                .datatype(source.getDatatype())
                .required(source.getRequired())
                .enumlist(source.getEnumlist())
                .min(source.getMin())
                .max(source.getMax())
                .maxlength(source.getMaxlength())
                .step(source.getStep())
                .unit(source.getUnit())
                .remark(source.getRemark())
                .build();
    }

    private static CommandDefinitionResultVO.Parameter toResponseParameter(ProductCommandResponseParamVO source) {
        return CommandDefinitionResultVO.Parameter.builder()
                .parameterCode(source.getParameterCode())
                .parameterName(source.getParameterName())
                .parameterDescription(source.getParameterDescription())
                .datatype(source.getDatatype())
                .enumlist(source.getEnumlist())
                .min(source.getMin())
                .max(source.getMax())
                .maxlength(source.getMaxlength())
                .remark(source.getRemark())
                .build();
    }

    /** 命中的服务与命令。跨服务重名时要把服务一并带出来报错，所以不能只留命令 */
    private record Matched(ProductServiceParamVO service, ProductCommandParamVO command) {
    }
}
