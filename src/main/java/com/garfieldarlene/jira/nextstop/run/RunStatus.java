package com.garfieldarlene.jira.nextstop.run;

/**
 * How a run went. NOT_RUN: a scheduled run was refused before anything moved. INTERRUPTED: Jira stopped
 * during the run, so some issues may have moved.
 */
public enum RunStatus { RUNNING, COMPLETED, PARTIALLY_COMPLETED, NOTHING_TO_MOVE, FAILED, NOT_RUN, INTERRUPTED }
