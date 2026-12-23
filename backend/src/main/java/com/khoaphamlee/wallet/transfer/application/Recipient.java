package com.khoaphamlee.wallet.transfer.application;

/** Someone who can receive money, with only the details the sender may see. */
public record Recipient(String phone, String maskedName) {}
