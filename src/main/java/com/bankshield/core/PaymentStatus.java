package com.bankshield.core;

/**
 * Life of a payment. CBS is called only while a payment is SENDING, and only one caller can move it there.
 */
public enum PaymentStatus {
    /** Cleared, not yet sent to CBS. */ APPROVED,
    /** Waiting for the customer's extra check. */ STEP_UP_REQUIRED,
    /** Waiting for a fraud analyst. */ HELD,
    /** Analyst has decided; a second person must approve. */ AWAITING_APPROVAL,
    /** Request to CBS is in progress. */ SENDING,
    /** CBS confirmed the debit. */ POSTED,
    /** CBS refused it; nothing was debited. */ CBS_REJECTED,
    /** CBS gave no clear answer; must be checked, never resent blindly. */ CBS_UNKNOWN,
    /** Blocked by a fixed rule. */ REJECTED,
    /** Refused after review. */ REFUSED,
    /** The customer did not finish the extra check in time. */ EXPIRED
}
