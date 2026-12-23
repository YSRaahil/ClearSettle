
package com.clearsettle.controller;

import com.clearsettle.dto.WalletResponse;
import com.clearsettle.entity.Wallet;
import com.clearsettle.repository.WalletRepository;

import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/wallets")
public class WalletController {

    private final WalletRepository walletRepository;

    public WalletController(WalletRepository walletRepository) {
        this.walletRepository = walletRepository;
    }

    @GetMapping("/me")
    @Transactional(readOnly = true)
    public ResponseEntity<WalletResponse> getMyWallet(
            Authentication authentication) {

        Wallet wallet = walletRepository
                .findByUser_Email(authentication.getName())
                .orElseThrow(() ->
                        new IllegalStateException("Wallet not found"));

        return ResponseEntity.ok(toResponse(wallet));
    }

    @GetMapping("/me/balance")
    @Transactional(readOnly = true)
    public ResponseEntity<WalletResponse> getMyBalance(
            Authentication authentication) {

        Wallet wallet = walletRepository
                .findByUser_Email(authentication.getName())
                .orElseThrow(() ->
                        new IllegalStateException("Wallet not found"));

        return ResponseEntity.ok(toResponse(wallet));
    }

    private WalletResponse toResponse(Wallet wallet) {
        return new WalletResponse(
                wallet.getId(),
                wallet.getBalance(),
                wallet.getVersion(),
                wallet.getCreatedAt(),
                wallet.getUpdatedAt()
        );
    }
}
