package aisafe.security.domain;

/**
 * Enumeration representing the different roles that users can have in the system.
 */
public enum Role {
    ADMIN,
    BACKOFFICE_OPERATOR,
    ATCC,
    MAINTENANCE_TECHNICIAN,
    MAINTENANCE_SUPERVISOR,
    // Assignment 3 roles (issued by Keycloak; also available for the legacy login)
    FLIGHT_PLANNER,
    MAINTENANCE_ENGINEER,
    /** Read-only access, including the event history of the aircraft. */
    AUDITOR
}
