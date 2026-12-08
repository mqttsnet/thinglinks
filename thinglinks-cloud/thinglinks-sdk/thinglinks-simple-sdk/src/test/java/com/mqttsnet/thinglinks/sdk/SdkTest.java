package com.mqttsnet.thinglinks.sdk;

import com.alibaba.fastjson2.JSON;
import org.junit.Test;
import com.mqttsnet.thinglinks.sdk.param.DemoFileDownloadParam;
import com.mqttsnet.thinglinks.sdk.param.DemoFileUploadParam;
import com.mqttsnet.thinglinks.sdk.param.GetBaseEmployeeParam;
import com.mqttsnet.thinglinks.sdk.param.PayTradeWapPayParam;
import com.mqttsnet.thinglinks.sdk.request.DemoFileDownloadRequest;
import com.mqttsnet.thinglinks.sdk.request.DemoFileUploadRequest;
import com.mqttsnet.thinglinks.sdk.request.GetBaseEmployeeRequest;
import com.mqttsnet.thinglinks.sdk.request.PayTradeWapPayRequest;
import com.mqttsnet.thinglinks.sdk.response.GetBaseEmployeeResponse;
import com.mqttsnet.thinglinks.sdk.response.GetProductResponse;
import com.mqttsnet.thinglinks.sdk.response.PayTradeWapPayResponse;
import com.mqttsnet.thinglinks.sdkcore.common.Result;
import com.mqttsnet.thinglinks.sdkcore.common.UploadFile;

import java.io.File;
import java.io.IOException;
import java.math.BigDecimal;
import java.text.SimpleDateFormat;
import java.util.Date;

/**
 * 测试SDK
 */
public class SdkTest extends SdkIntegrationSupport {

    /**
     * 测试 查询员工
     */
    @Test
    public void testGetBaseEmployee() {
        // 创建请求对象
        GetBaseEmployeeParam param = new GetBaseEmployeeParam();
        // 请求参数
        GetBaseEmployeeRequest model = new GetBaseEmployeeRequest();
        model.setId(339843960220418056L);
        param.setBizModel(model);

        // 发送请求
        Result<GetBaseEmployeeResponse> result = openClient().execute(param);

        if (result.isSuccess()) {
            GetBaseEmployeeResponse response = result.getData();
            // 返回结果
            System.out.printf("response:%s%n", JSON.toJSONString(response));
        } else {
            System.out.println("错误，subCode:" + JSON.toJSONString(result) + ", subMsg:" + result.getSubMsg());
        }
    }

    /**
     * 测试 - 手机网站支付接口
     */
    @Test
    public void testTradeWapPay() {
        PayTradeWapPayParam param = new PayTradeWapPayParam();
        PayTradeWapPayRequest model = new PayTradeWapPayRequest();
        model.setOutTradeNo("70501111111S001111119");
        model.setTotalAmount(new BigDecimal("1000"));
        model.setSubject("衣服");
        model.setProductCode("QUICK_WAP_WAY");

        param.setBizModel(model);

        Result<PayTradeWapPayResponse> result = openClient().execute(param);
        if (result.isSuccess()) {
            PayTradeWapPayResponse response = result.getData();
            System.out.println(response);
        } else {
            System.out.println(result);
        }
    }


    // 文件上传
    @Test
    public void testUpload() throws IOException {
        DemoFileUploadParam request = new DemoFileUploadParam();
        request.setNotifyUrl("");

        DemoFileUploadRequest model = new DemoFileUploadRequest();
        model.setProductName("上传文件参数");
        model.setAddTime(new SimpleDateFormat("yyyy-MM-dd HH:mm:ss").format(new Date()));
        request.setBizModel(model);

        String root = System.getProperty("user.dir");
        System.out.println(root);
        // 这里演示将resources下的两个文件上传到服务器
        request.addFile(new UploadFile("idCardFront", new File(root + "/src/test/resources/file1.txt")));
        request.addFile(new UploadFile("idCardBack", new File(root + "/src/test/resources/file2.txt")));

        Result<GetProductResponse> result = openClient().execute(request);

        System.out.println("--------------------");
        if (result.isSuccess()) {
            GetProductResponse response = result.getData();
            System.out.println("您上传的文件信息：" + response);
        } else {
            System.out.println(JSON.toJSONString(result));
        }
        System.out.println("--------------------");
    }


    @Test
    public void testDownload() {
        DemoFileDownloadParam request = new DemoFileDownloadParam();
        DemoFileDownloadRequest model = new DemoFileDownloadRequest();
        model.setId(123);
        request.setBizModel(model);
        Result<Object> execute = openClient().execute(request);

        System.out.println(execute);
    }

}
