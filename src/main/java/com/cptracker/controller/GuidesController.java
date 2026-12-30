package com.cptracker.controller;

import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;

/**
 * Serves the static HTML SEO guide pages at clean, extensionless URLs.
 * Only exact guide paths are mapped so unknown routes continue to return 404.
 */
@Controller
public class GuidesController {

    @GetMapping({"/guides/track-leetcode-progress", "/guides/track-leetcode-progress/"})
    public String trackLeetcodeProgress() {
        return "forward:/guides/track-leetcode-progress.html";
    }

    @GetMapping({"/guides/track-contest-attendance", "/guides/track-contest-attendance/"})
    public String trackContestAttendance() {
        return "forward:/guides/track-contest-attendance.html";
    }
}
