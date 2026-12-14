package dev.tiergate.model;

/** Whether a task's prompt may be sent to a hosted model. */
public enum Sensitivity {
    /** May be sent to any tier. */
    PUBLIC,
    /** Must stay on the local tier. Never sent to a hosted model. */
    SENSITIVE
}
