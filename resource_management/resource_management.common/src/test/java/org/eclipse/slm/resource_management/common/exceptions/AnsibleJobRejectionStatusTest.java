package org.eclipse.slm.resource_management.common.exceptions;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import static org.assertj.core.api.Assertions.assertThat;

class AnsibleJobRejectionStatusTest {

    @ParameterizedTest
    @CsvSource({
            "400, BAD_REQUEST",
            "401, FORBIDDEN",
            "403, FORBIDDEN",
            "404, NOT_FOUND",
            "409, SERVICE_UNAVAILABLE",
            "500, SERVICE_UNAVAILABLE",
            "503, SERVICE_UNAVAILABLE",
            "0, SERVICE_UNAVAILABLE"
    })
    void mapsStatusOfTheAnsibleService(int ansibleServiceStatus, HttpStatus expected) {
        assertThat(AnsibleJobRejectionStatus.of(ansibleServiceStatus)).isEqualTo(expected);
    }

    @Test
    void responseStatusExceptionCarriesMappedStatusAndReasonWithoutCause() {
        var exception = AnsibleJobRejectionStatus.toResponseStatusException(404, "Cluster could not be deleted");

        assertThat(exception.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(exception.getReason()).isEqualTo("Cluster could not be deleted");
        assertThat(exception.getCause()).isNull();
    }
}
