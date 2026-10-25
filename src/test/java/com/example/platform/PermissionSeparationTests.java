package com.example.platform;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Method;

import com.example.platform.accounts.product.api.AccountProductController;
import com.example.platform.closing.api.DailyClosureController;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.prepost.PreAuthorize;

class PermissionSeparationTests {
    @Test
    void productLimitMutationDoesNotReuseGeneralProductUpdateAuthority() throws Exception {
        Method limits = AccountProductController.class.getMethod("updateLimits", java.util.UUID.class,
                com.example.platform.accounts.product.api.UpdateAccountProductLimitsRequest.class);
        Method channel = AccountProductController.class.getMethod("configureChannelLimit", java.util.UUID.class,
                com.example.platform.accounts.product.api.ConfigureAccountProductChannelLimitRequest.class);
        assertThat(limits.getAnnotation(PreAuthorize.class).value()).isEqualTo(
                "hasAuthority('accounts:products:limits:update')");
        assertThat(channel.getAnnotation(PreAuthorize.class).value()).isEqualTo(
                "hasAuthority('accounts:products:channel-limits:update')");
    }

    @Test
    void dailyClosureExecutionDoesNotReuseStartAuthority() throws Exception {
        Method execute = DailyClosureController.class.getMethod("execute", java.util.UUID.class);
        assertThat(execute.getAnnotation(PreAuthorize.class).value()).isEqualTo(
                "hasAuthority('operations:eod:execute')");
    }
}
