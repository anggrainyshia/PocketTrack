package com.example.pockettrack.domain

import com.example.pockettrack.data.Transaction

object TransactionTotals {
    fun usdTotal(transactions: List<Transaction>, type: String): Double =
        transactions.filter { !it.isRecurring && it.type == type }.sumOf { it.amountInUsd }
}
