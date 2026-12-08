package com.mqttsnet.thinglinks.generator.utils.inner;

import com.baomidou.mybatisplus.annotation.DbType;
import com.mqttsnet.thinglinks.generator.config.GeneratorConfig;
import com.mqttsnet.thinglinks.generator.entity.DefGenTable;
import com.mqttsnet.thinglinks.generator.entity.DefGenTableColumn;
import com.mqttsnet.thinglinks.generator.enumeration.EntitySuperClassEnum;
import com.mqttsnet.thinglinks.generator.enumeration.SuperClassEnum;
import com.mqttsnet.thinglinks.generator.enumeration.TplEnum;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PackageUtilsTest {

    @Test
    void shortFieldImportsNumberCompatibleRangeConstraints() {
        GeneratorConfig generatorConfig = new GeneratorConfig();
        DefGenTable table = new DefGenTable();
        table.setEntityName("Demo");
        table.setModuleName("demo");
        table.setParent("com.example");
        table.setChildPackageName("");
        table.setIsLombok(true);
        table.setIsChain(true);
        table.setIsDs(false);
        table.setEntitySuperClass(EntitySuperClassEnum.ENTITY);
        table.setSuperClass(SuperClassEnum.SUPER_CLASS);
        table.setTplType(TplEnum.SIMPLE);

        DefGenTableColumn field = new DefGenTableColumn();
        field.setName("short_value");
        field.setJavaField("shortValue");
        field.setJavaType("Short");
        field.setType("SHORT");
        field.setIsPk(false);
        field.setIsRequired(false);
        field.setIsIncrement(false);
        field.setIsVersionField(false);
        field.setIsLogicDeleteField(false);

        Map<String, Object> model = new HashMap<>();
        model.put("package", PackageUtils.getPackage(table, generatorConfig));
        Map<String, Object> packages = PackageUtils.getImportPackages(
                DbType.MYSQL, table, generatorConfig, List.of(field), model);

        @SuppressWarnings("unchecked")
        Set<String> imports = (Set<String>) packages.get("saveVoImport");
        assertTrue(imports.contains("jakarta.validation.constraints.Min"));
        assertTrue(imports.contains("jakarta.validation.constraints.Max"));
        assertFalse(imports.contains("jakarta.validation.constraints.Size"));
    }
}
