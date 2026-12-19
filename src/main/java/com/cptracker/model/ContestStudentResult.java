package com.cptracker.model;

/**
 * Result of checking one student's attendance and solved count in a contest or date window.
 */
public record ContestStudentResult(
        String registerNumber,
        String studentName,
        String handle,
        String attended,
        String problemsSolved,
        CellStatus statusType,
        String hint,
        String note
) {
    public ContestStudentResult(
            String registerNumber,
            String studentName,
            String handle,
            String attended,
            String problemsSolved,
            String note
    ) {
        this(registerNumber, studentName, handle, attended, problemsSolved, CellStatus.SUCCESS, "", note);
    }

    public static ContestStudentResult error(
            String registerNumber,
            String studentName,
            String handle,
            CellStatus statusType,
            String hint,
            String note
    ) {
        return new ContestStudentResult(registerNumber, studentName, handle, "Error", "Error", statusType, hint, note);
    }

    public static ContestStudentResult error(String registerNumber, String studentName, String handle, String note) {
        return error(registerNumber, studentName, handle, CellStatus.TEMP_ERROR, "Temporary error", note);
    }
}
