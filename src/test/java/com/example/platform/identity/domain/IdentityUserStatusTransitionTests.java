package com.example.platform.identity.domain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.stream.Stream;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

class IdentityUserStatusTransitionTests {

    @ParameterizedTest(name = "{0} -> {1} allowed={2}")
    @MethodSource("allStatusPairs")
    void enforcesEveryStatusPair(
            IdentityUserStatus initialStatus,
            IdentityUserStatus requestedStatus,
            boolean allowed) {
        IdentityUser user = userIn(initialStatus);

        assertEquals(allowed, initialStatus.canTransitionTo(requestedStatus));
        if (allowed) {
            user.changeStatus(requestedStatus);
            assertEquals(requestedStatus, user.getStatus());
        } else {
            assertThrows(IdentityUserStatusTransitionException.class,
                    () -> user.changeStatus(requestedStatus));
            assertEquals(initialStatus, user.getStatus());
        }
    }

    private static Stream<Arguments> allStatusPairs() {
        return Stream.of(IdentityUserStatus.values())
                .flatMap(from -> Stream.of(IdentityUserStatus.values())
                        .map(to -> Arguments.of(from, to, from.canTransitionTo(to))));
    }

    private static IdentityUser userIn(IdentityUserStatus status) {
        IdentityUser user = IdentityUser.pendingUser();
        switch (status) {
            case PENDING_ACTIVATION -> { }
            case ACTIVE -> user.changeStatus(IdentityUserStatus.ACTIVE);
            case SUSPENDED -> {
                user.changeStatus(IdentityUserStatus.ACTIVE);
                user.changeStatus(IdentityUserStatus.SUSPENDED);
            }
            case CLOSED -> user.changeStatus(IdentityUserStatus.CLOSED);
        }
        assertTrue(user.getStatus() == status);
        return user;
    }
}
