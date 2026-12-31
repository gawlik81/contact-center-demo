package com.contactcenter.domain.telephony.ringfirst;

/** BE-433: passes a dialer / scheduled callback call on when the rung agent did not take it. */
public interface DialerLegTakeover {

    /**
     * Gives the call of {@code ended} to another free eligible agent (each at most once per call) and rings them.
     * Idempotent for one ended leg. The caller runs with the tenant's {@code TenantContext}.
     *
     * @return {@code false} when nobody is left: the caller gives the customer's call up. {@code true} also when there
     *         is nothing left to do (the call is over, or was passed on already)
     */
    boolean takeOver(AgentLeg ended);

    /**
     * The agent's leg connected: the contact gets their AGENT stage; from now on a browser call ends like any web
     * call (the dialer's own ACW). Sets the leg's tenant itself.
     */
    void legAnswered(AgentLeg leg);

    /** An answer learned only from the end of the leg: the AGENT stage, opened and closed. Sets the tenant itself. */
    void endedLegAnswered(AgentLeg leg);

    /** The customer hung up while a browser offer was still unconnected: remove the card, undo its "BUSY". */
    void webOfferCancelled(AgentLeg leg);
}
