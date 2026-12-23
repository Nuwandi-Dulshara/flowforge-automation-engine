package com.flowforge.execution;

import com.flowforge.workspace.Workspaces;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;

record ExecutionDates(LocalDate from, LocalDate through) {
    static ExecutionDates range(int days, LocalDate from, LocalDate through) {
        if (from == null && through == null) {
            if (days < 1 || days > 365) throw Workspaces.bad("Select a date range from 1 to 365 days.");
            through = LocalDate.now(ZoneOffset.UTC);
            from = through.minusDays(days - 1L);
        }
        if (from == null || through == null || through.isBefore(from) || ChronoUnit.DAYS.between(from, through) >= 365
                || from.getYear() < 1 || through.getYear() >= 9999) {
            throw Workspaces.bad("Select a valid date range of at most 365 days.");
        }
        return new ExecutionDates(from, through);
    }
}
