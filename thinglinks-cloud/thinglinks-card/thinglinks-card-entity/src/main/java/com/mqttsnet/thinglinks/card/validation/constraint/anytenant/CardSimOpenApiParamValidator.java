package com.mqttsnet.thinglinks.card.validation.constraint.anytenant;

import com.mqttsnet.thinglinks.card.vo.param.CardSimOpenApiParam;
import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;

/**
 * -----------------------------------------------------------------------------
 * File Name: CardSimOpenApiParamValidator
 * -----------------------------------------------------------------------------
 * Description:
 * <p>
 * -----------------------------------------------------------------------------
 *
 * @author xiaonannet
 * @version 1.0
 * -----------------------------------------------------------------------------
 * Revision History:
 * Date         Author          Version     Description
 * --------      --------     -------   --------------------
 * 2024/7/16       xiaonannet        1.0        Initial creation
 * -----------------------------------------------------------------------------
 * @email
 * @date 2024/7/16 10:53
 */
public class CardSimOpenApiParamValidator implements ConstraintValidator<ValidCardSimOpenApiParam, CardSimOpenApiParam> {

    @Override
    public void initialize(ValidCardSimOpenApiParam constraintAnnotation) {
    }

    @Override
    public boolean isValid(CardSimOpenApiParam param, ConstraintValidatorContext context) {
        if (param == null) {
            context.buildConstraintViolationWithTemplate("参数不能为空")
                    .addConstraintViolation();
            return false;
        }

        boolean iccidPresent = param.getIccid() != null && !param.getIccid().isBlank();
        boolean cardNumberPresent = param.getCardNumber() != null && !param.getCardNumber().isBlank();

        if (!iccidPresent && !cardNumberPresent) {
            context.buildConstraintViolationWithTemplate("ICCID和卡号必须存在一个")
                    .addPropertyNode("iccid")
                    .addConstraintViolation();
            context.buildConstraintViolationWithTemplate("ICCID和卡号必须存在一个")
                    .addPropertyNode("cardNumber")
                    .addConstraintViolation();
        }

        // 禁用默认的错误消息
        context.disableDefaultConstraintViolation();

        return iccidPresent || cardNumberPresent;
    }
}
