package com.mqttsnet.thinglinks.sdk;

import com.alibaba.fastjson2.JSON;
import com.mqttsnet.thinglinks.sdk.param.product.IotNorthboundProductManagerGetDetailParam;
import com.mqttsnet.thinglinks.sdk.param.product.IotNorthboundProductManagerGetThingModelParam;
import com.mqttsnet.thinglinks.sdk.request.product.IotNorthboundProductGetDetailRequest;
import com.mqttsnet.thinglinks.sdk.request.product.IotNorthboundProductGetThingModelRequest;
import com.mqttsnet.thinglinks.sdk.response.product.IotNorthboundProductGetDetailResponse;
import com.mqttsnet.thinglinks.sdk.response.product.IotNorthboundProductGetThingModelResponse;
import com.mqttsnet.thinglinks.sdkcore.common.Result;
import org.junit.Test;

/**
 * Description:
 * 北向API-产品管理测试类
 * 测试SDK
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026/01/22
 */
public class IotNorthboundProductManagerTest extends SdkIntegrationSupport {


    /**
     * 测试查询产品详情
     */
    @Test
    public void testGetProductDetail() {
        // 假设这是已存在的产品标识
        String productIdentification = "1656177939456000"; // 请替换为实际的产品标识

        // 1. 构建请求参数
        IotNorthboundProductGetDetailRequest request = new IotNorthboundProductGetDetailRequest();
        request.setProductIdentification(productIdentification);

        // 2. 封装API参数
        IotNorthboundProductManagerGetDetailParam param = new IotNorthboundProductManagerGetDetailParam();
        param.setBizModel(request);

        try {
            // 3. 打印请求参数
            System.out.println("=== 请求参数 ===");
            System.out.println(JSON.toJSONString(param));

            // 4. 调用接口
            System.out.println("正在调用查询产品详情接口...");
            System.out.println("产品标识: " + productIdentification);
            Result<IotNorthboundProductGetDetailResponse> result = openClient().execute(param);

            // 5. 处理结果
            if (result.isSuccess()) {
                IotNorthboundProductGetDetailResponse response = result.getData();
                System.out.println("=== 查询成功 ===");
                System.out.println("产品ID: " + response.getId());
                System.out.println("产品标识: " + response.getProductIdentification());
                System.out.println("产品名称: " + response.getProductName());
                System.out.println("产品类型: " + response.getProductType());
                System.out.println("厂商ID: " + response.getManufacturerId());
                System.out.println("厂商名称: " + response.getManufacturerName());
                System.out.println("产品型号: " + response.getModel());
                System.out.println("协议类型: " + response.getProtocolType());
                System.out.println("完整响应: " + JSON.toJSONString(response));
            } else {
                System.out.println("=== 查询失败 ===");
                System.out.println("错误码: " + result.getSubCode());
                System.out.println("错误信息: " + result.getSubMsg());
            }
        } catch (Exception e) {
            System.out.println("!!! 发生异常 !!!");
            e.printStackTrace();
        }
    }

    /**
     * 测试查询产品物模型
     */
    @Test
    public void testGetProductThingModel() {
        // 假设这是已存在的产品标识
        String productIdentification = "1656177939456000"; // 请替换为实际的产品标识

        // 1. 构建请求参数
        IotNorthboundProductGetThingModelRequest request = new IotNorthboundProductGetThingModelRequest();
        request.setProductIdentification(productIdentification);

        // 2. 封装API参数
        IotNorthboundProductManagerGetThingModelParam param = new IotNorthboundProductManagerGetThingModelParam();
        param.setBizModel(request);

        try {
            // 3. 打印请求参数
            System.out.println("=== 请求参数 ===");
            System.out.println(JSON.toJSONString(param));

            // 4. 调用接口
            System.out.println("正在调用查询产品物模型接口...");
            System.out.println("产品标识: " + productIdentification);
            Result<IotNorthboundProductGetThingModelResponse> result = openClient().execute(param);

            // 5. 处理结果
            if (result.isSuccess()) {
                IotNorthboundProductGetThingModelResponse response = result.getData();
                System.out.println("=== 查询成功 ===");
                System.out.println("应用ID: " + response.getAppId());
                System.out.println("产品标识: " + response.getProductIdentification());
                System.out.println("产品名称: " + response.getProductName());
                System.out.println("产品类型: " + response.getProductType());
                System.out.println("厂商ID: " + response.getManufacturerId());
                System.out.println("厂商名称: " + response.getManufacturerName());
                System.out.println("产品型号: " + response.getModel());
                System.out.println("协议类型: " + response.getProtocolType());
                System.out.println("产品版本: " + response.getActiveVersionNo());

                // 打印服务信息
                if (response.getServices() != null && !response.getServices().isEmpty()) {
                    System.out.println("=== 物模型服务列表 ===");
                    for (IotNorthboundProductGetThingModelResponse.ThingModelService service : response.getServices()) {
                        System.out.println("  服务编码: " + service.getServiceCode());
                        System.out.println("  服务名称: " + service.getServiceName());
                        System.out.println("  服务状态: " + service.getServiceStatus());

                        // 打印属性信息
                        if (service.getProperties() != null && !service.getProperties().isEmpty()) {
                            System.out.println("  === 服务属性列表 ===");
                            for (IotNorthboundProductGetThingModelResponse.ThingModelProperty property : service.getProperties()) {
                                System.out.println("    属性编码: " + property.getPropertyCode());
                                System.out.println("    属性名称: " + property.getPropertyName());
                                System.out.println("    数据类型: " + property.getDatatype());
                                System.out.println("    单位: " + property.getUnit());
                                System.out.println("    ---");
                            }
                        }

                        // 打印命令信息
                        if (service.getCommands() != null && !service.getCommands().isEmpty()) {
                            System.out.println("  === 服务命令列表 ===");
                            for (IotNorthboundProductGetThingModelResponse.ThingModelCommand command : service.getCommands()) {
                                System.out.println("    命令编码: " + command.getCommandCode());
                                System.out.println("    命令名称: " + command.getCommandName());
                                System.out.println("    命令描述: " + command.getDescription());

                                // 打印命令请求参数
                                if (command.getRequests() != null && !command.getRequests().isEmpty()) {
                                    System.out.println("    === 命令请求参数 ===");
                                    for (IotNorthboundProductGetThingModelResponse.ThingModelCommandRequest req : command.getRequests()) {
                                        System.out.println("      参数编码: " + req.getParameterCode());
                                        System.out.println("      参数名称: " + req.getParameterName());
                                        System.out.println("      数据类型: " + req.getDatatype());
                                    }
                                }

                                // 打印命令响应参数
                                if (command.getResponses() != null && !command.getResponses().isEmpty()) {
                                    System.out.println("    === 命令响应参数 ===");
                                    for (IotNorthboundProductGetThingModelResponse.ThingModelCommandResponse resp : command.getResponses()) {
                                        System.out.println("      参数编码: " + resp.getParameterCode());
                                        System.out.println("      参数名称: " + resp.getParameterName());
                                        System.out.println("      数据类型: " + resp.getDatatype());
                                    }
                                }
                                System.out.println("    ---");
                            }
                        }
                        System.out.println("  ===========================");
                    }
                }

                System.out.println("完整响应: " + JSON.toJSONString(response));
            } else {
                System.out.println("=== 查询失败 ===");
                System.out.println("错误码: " + result.getSubCode());
                System.out.println("错误信息: " + result.getSubMsg());
            }
        } catch (Exception e) {
            System.out.println("!!! 发生异常 !!!");
            e.printStackTrace();
        }
    }

}
