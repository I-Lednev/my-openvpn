/*
 * Copyright © 2017-2023 WireGuard LLC. All Rights Reserved.
 * SPDX-License-Identifier: Apache-2.0
 *
 * Compile-time-only nullability marker. The original class imports JSR-305
 * (javax.annotation) purely for static analysis; this build does not use that
 * toolchain, so the annotation is kept local and dependency-free.
 */

package org.amnezia.awg.util;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

@Retention(RetentionPolicy.CLASS)
@Target({ElementType.TYPE, ElementType.FIELD, ElementType.METHOD, ElementType.PARAMETER})
public @interface NonNullForAll {
}
