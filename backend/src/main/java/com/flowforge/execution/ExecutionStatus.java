package com.flowforge.execution;

import com.flowforge.workspace.Workspaces;

enum ExecutionStatus {
    QUEUED, RUNNING, PAUSE_REQUESTED, PAUSED, CANCEL_REQUESTED, CANCELLED, SUCCESS, FAILED, TIMED_OUT,
    WAITING_CHILD, WAITING_PARALLEL, RETRY_WAITING;

    enum Command { PAUSE, RESUME, CANCEL }

    ExecutionStatus requested(Command command) {
        var next = switch (command) {
            case PAUSE -> switch (this) {
                case QUEUED, RETRY_WAITING -> PAUSED;
                case RUNNING, WAITING_CHILD, WAITING_PARALLEL -> PAUSE_REQUESTED;
                case PAUSE_REQUESTED, PAUSED -> this;
                default -> null;
            };
            case RESUME -> switch (this) {
                case PAUSED, PAUSE_REQUESTED -> QUEUED;
                default -> null;
            };
            case CANCEL -> switch (this) {
                case QUEUED, PAUSED, RETRY_WAITING -> CANCELLED;
                case RUNNING, PAUSE_REQUESTED, WAITING_CHILD, WAITING_PARALLEL -> CANCEL_REQUESTED;
                case CANCEL_REQUESTED, CANCELLED -> this;
                default -> null;
            };
        };
        if (next == null) throw Workspaces.conflict("This action is unavailable for the current execution status.");
        return next;
    }
}
