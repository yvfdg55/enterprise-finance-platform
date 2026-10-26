package com.example.platform.transfer.api;

import java.util.UUID;

import com.example.platform.transfer.application.InternalTransferCommand;
import com.example.platform.transfer.application.InternalTransferService;
import com.example.platform.transfer.domain.InternalTransferRecord;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/transfers")
public class InternalTransferController {
    private final InternalTransferService transfers;
    public InternalTransferController(InternalTransferService transfers) { this.transfers = transfers; }

    @PostMapping
    public ResponseEntity<InternalTransferApiModels.Response> create(
            @Valid @RequestBody InternalTransferApiModels.CreateRequest request) {
        InternalTransferRecord result = transfers.create(new InternalTransferCommand(request.sourceAccountId(),
                request.destinationAccountId(), request.amount(), request.currencyCode(), request.idempotencyKey()));
        HttpStatus status = result.status().name().equals("COMPLETED") ? HttpStatus.CREATED
                : result.status().name().equals("FAILED") ? HttpStatus.CONFLICT : HttpStatus.ACCEPTED;
        return ResponseEntity.status(status).body(response(result));
    }

    @GetMapping("/{transferId}")
    public InternalTransferApiModels.Response get(@PathVariable UUID transferId) {
        return response(transfers.get(transferId));
    }

    private InternalTransferApiModels.Response response(InternalTransferRecord result) {
        return new InternalTransferApiModels.Response(result.transferId(), result.sourceAccountId(),
                result.destinationAccountId(), result.amount(), result.currencyCode(), result.status().name(),
                result.failureCode(), result.sourceReservationId(), result.debitLedgerEntryId(),
                result.creditLedgerEntryId(), result.createdAt(), result.completedAt());
    }
}
