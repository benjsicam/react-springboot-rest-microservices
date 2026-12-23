package com.benjsicam.blog.gateway.openapi;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * An endpoint for signed-in users: it needs the access token cookie, and answers 401 without it.
 * With {@code optional}, a visitor may call it too, and a signed-in user sees more (their drafts);
 * an access token that is invalid or has expired is still answered 401.
 */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
public @interface SignedIn {

    boolean optional() default false;
}
