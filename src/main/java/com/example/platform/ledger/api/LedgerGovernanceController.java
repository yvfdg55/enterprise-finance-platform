package com.example.platform.ledger.api;

import com.example.platform.ledger.application.LedgerGovernanceService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/ledger/governance")
public class LedgerGovernanceController {

    private final LedgerGovernanceService governance;

    public LedgerGovernanceController(LedgerGovernanceService governance) {
        this.governance = governance;
    }

    @PostMapping("/currencies")
    @ResponseStatus(HttpStatus.CREATED)
    public void proposeCurrency(@Valid @RequestBody CurrencyProposal request) {
        governance.proposeCurrency(request.code(), request.numericCode(), request.nameEn(), request.nameAr(),
                request.fractionDigits(), request.sourceName(), request.sourceVersion());
    }

    @PostMapping("/currencies/{code}/approve")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void approveCurrency(@PathVariable String code) {
        governance.approveCurrency(code);
    }

    @PostMapping("/chart-releases")
    @ResponseStatus(HttpStatus.CREATED)
    public void proposeChartRelease(@Valid @RequestBody ChartReleaseProposal request) {
        governance.proposeChartRelease(request.versionCode(), request.sourceName(), request.sourceVersion());
    }

    @PostMapping("/chart-releases/{versionCode}/approve")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void approveChartRelease(@PathVariable String versionCode) {
        governance.approveChartRelease(versionCode);
    }

    public record CurrencyProposal(
            @NotBlank @Pattern(regexp = "[A-Z]{3}") String code,
            @NotNull @Min(1) @Max(999) Integer numericCode,
            @NotBlank String nameEn,
            @NotBlank String nameAr,
            @Min(0) @Max(8) int fractionDigits,
            @NotBlank String sourceName,
            @NotBlank String sourceVersion) {
    }

    public record ChartReleaseProposal(
            @NotBlank @Pattern(regexp = "[A-Z0-9][A-Z0-9._-]{0,63}") String versionCode,
            @NotBlank String sourceName,
            @NotBlank String sourceVersion) {
    }
}
