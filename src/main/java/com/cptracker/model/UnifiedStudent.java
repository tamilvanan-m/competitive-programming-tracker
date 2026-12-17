package com.cptracker.model;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Represents one student matched across selected platform sheets by register number.
 */
public class UnifiedStudent {

    private final String registerNumber;
    private String displayName;
    private final Map<String, String> usernames = new LinkedHashMap<>();
    private final Map<String, String> namesByPlatform = new LinkedHashMap<>();
    private final List<String> issues = new ArrayList<>();

    public UnifiedStudent(String registerNumber, String displayName) {
        this.registerNumber = registerNumber;
        this.displayName = displayName;
    }

    public String getRegisterNumber() {
        return registerNumber;
    }

    public String getDisplayName() {
        return displayName;
    }

    public void setDisplayName(String displayName) {
        this.displayName = displayName;
    }

    public Map<String, String> getUsernames() {
        return usernames;
    }

    public Map<String, String> getNamesByPlatform() {
        return namesByPlatform;
    }

    public List<String> getIssues() {
        return issues;
    }
}
