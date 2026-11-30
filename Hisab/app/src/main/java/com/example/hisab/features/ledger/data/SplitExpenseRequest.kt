package com.example.hisab.features.ledger.data

data class SplitExpenseRequest(val groupId: String, val amount: Double, val description: String,
    val clientOperationId: String, val membershipHash: String)

data class SplitExpenseResponse(val operationId: String, val entryCount: Int)

data class RepaymentCommand(val groupId: String, val creditorId: String, val amounts: Map<String, Double>,
    val description: String, val clientOperationId: String)
