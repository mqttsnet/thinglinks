package com.mqttsnet.thinglinks.generator.utils;

import freemarker.template.Template;
import freemarker.template.TemplateException;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.StringWriter;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BackendTemplateCompatibilityTest {

    @Test
    void resultVoWithoutLombokDoesNotGenerateLombokBuilderAnnotation() throws IOException, TemplateException {
        String source = render("/templates/backend/java/resultVO.java.ftl", Map.ofEntries(
                Map.entry("package", Map.of("ResultVO", "com.example.demo.vo.result")),
                Map.entry("resultVoImport", List.of()),
                Map.entry("table", Map.of(
                        "comment", "演示表",
                        "isLombok", false,
                        "isChain", false,
                        "swaggerComment", "演示表",
                        "entityName", "Demo"
                )),
                Map.entry("author", "mqttsnet"),
                Map.entry("datetime", "2026-08-12"),
                Map.entry("resultVoName", "DemoResultVO"),
                Map.entry("pkField", Map.of(
                        "swaggerComment", "主键",
                        "javaType", "Long",
                        "javaField", "id"
                )),
                Map.entry("fields", List.of()),
                Map.entry("isTreeEntity", false)
        ));

        assertFalse(source.contains("@Builder.Default"));
    }

    @Test
    void numericRangeUsesBeanValidationAnnotationsSupportedByNumberTypes() throws IOException, TemplateException {
        Map<String, Object> field = Map.ofEntries(
                Map.entry("comment", "短整数"),
                Map.entry("swaggerComment", "短整数"),
                Map.entry("isRequired", false),
                Map.entry("isPk", false),
                Map.entry("javaType", "Short"),
                Map.entry("type", "SHORT"),
                Map.entry("size", 5L),
                Map.entry("javaField", "shortValue"),
                Map.entry("customMap", Map.of("fieldComment", "短整数"))
        );
        String source = render("/templates/backend/java/saveVO.java.ftl", Map.ofEntries(
                Map.entry("package", Map.of("SaveVO", "com.example.demo.vo.save")),
                Map.entry("saveVoImport", List.of(
                        "jakarta.validation.constraints.Min",
                        "jakarta.validation.constraints.Max"
                )),
                Map.entry("table", Map.of(
                        "comment", "演示表",
                        "isLombok", true,
                        "isChain", true,
                        "swaggerComment", "演示表",
                        "entityName", "Demo",
                        "tplType", "SIMPLE"
                )),
                Map.entry("author", "mqttsnet"),
                Map.entry("datetime", "2026-08-12"),
                Map.entry("saveVoName", "DemoSaveVO"),
                Map.entry("fields", List.of(field)),
                Map.entry("isTreeEntity", false),
                Map.entry("TPL_MAIN_SUB", "MAIN_SUB")
        ));

        assertTrue(source.contains("@Min(value = Short.MIN_VALUE"));
        assertTrue(source.contains("@Max(value = Short.MAX_VALUE"));
        assertFalse(source.contains("@Size(min = Short.MIN_VALUE"));
    }

    private static String render(String path, Map<String, Object> model) throws IOException, TemplateException {
        Template template = TemplateUtils.getTemplate(path);
        StringWriter output = new StringWriter();
        template.process(model, output);
        return output.toString();
    }
}
