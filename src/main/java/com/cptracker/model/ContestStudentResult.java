package com.cptracker.model;

/**
 * Result of checking one student's attendance and solved count in a contest.
 */
public record ContestStudentResult(
        String registerNumber,
        String studentName,
        String handle,
        String attended,
        String problemsSolved,
        String note
) {
    public static ContestStudentResult error(String registerNumber, String studentName, String handle, String note) {
        return new ContestStudentResult(registerNumber, studentName, handle, "Error", "Error", note);
    }
}
