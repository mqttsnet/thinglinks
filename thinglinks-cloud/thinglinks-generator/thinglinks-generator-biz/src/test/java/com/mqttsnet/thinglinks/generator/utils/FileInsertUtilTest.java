package com.mqttsnet.thinglinks.generator.utils;

import cn.hutool.core.util.ReflectUtil;
import com.mqttsnet.thinglinks.model.constant.EchoApi;

import java.lang.reflect.Field;

/**
 * @author mqttsnet
 * @version v1.0
 * @date 2022/4/20 5:15 PM
 * @create [2022/4/20 5:15 PM ] [mqttsnet] [初始创建]
 */
public class FileInsertUtilTest {

    //测试方法
    public static void main(String[] args) {
//        FileInsertUtil ic = FileInsertUtil.of("thinglinks-public/thinglinks-model/src/main/java/com/mqttsnet/thinglinks/model/constant/EchoDictType.java", "String sssss = \"asfasf\";", "123131a");
//        ic.insertFile();
//        String insert = ic.insert();

//        Map<String, String> dictRefMap = new HashMap<>();
//        dictRefMap.put("Global", "asfasfasf");
//        dictRefMap.put("Msg", "String sss = ddd");
//        FileInsertUtil ic = FileInsertUtil.of("thinglinks-public/thinglinks-model/src/main/java/com/mqttsnet/thinglinks/model/constant/EchoDictType.java", dictRefMap);
//        String s = ic.replaceAll();
//        System.out.println(s);

//        String con = FileUtils.readFileToString(new File("thinglinks-public/thinglinks-model/src/main/java/com/mqttsnet/thinglinks/model/constant/EchoDictType.java"), StandardCharsets.UTF_8);
//        String str = StrUtil.format(FileInsertUtil.SLOT, "Global");
//        String value  = str + "\r\n" + FileInsertUtil.repeatIndent(2) +  "String XXX = \"XXX\";";
//        String global = StrUtil.replace(con, str, value);
//        System.out.println(global);


        Field[] fields = ReflectUtil.getFields(EchoApi.class);

        System.out.println(fields);


    }
}
