package com.storefront.order;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

import jakarta.validation.Constraint;
import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;
import jakarta.validation.Payload;

import com.storefront.payment.PaymentMethod;

/** A payment token belongs to card and UPI payments only; cash on delivery has nothing to authorise (decision D-38). */
@Documented
@Constraint(validatedBy = TokenOnlyForPrepaid.Validator.class)
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@interface TokenOnlyForPrepaid {

	String message() default "is only allowed for card and UPI payments";

	Class<?>[] groups() default {};

	Class<? extends Payload>[] payload() default {};

	class Validator implements ConstraintValidator<TokenOnlyForPrepaid, OrderRequest.Payment> {

		@Override
		public boolean isValid(OrderRequest.Payment payment, ConstraintValidatorContext context) {
			if (payment == null || payment.token() == null || payment.method() != PaymentMethod.COD) {
				return true;
			}
			context.disableDefaultConstraintViolation();
			context.buildConstraintViolationWithTemplate(context.getDefaultConstraintMessageTemplate())
				.addPropertyNode("token")
				.addConstraintViolation();
			return false;
		}
	}
}
