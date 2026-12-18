package com.attendance.model;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

@Data
@Document(collection = "attendance_records")
public class AttendanceSession {
    @Id
    private String id;
    private String date;
    private String subject;
    private String department;
    private String year;
    private String division;
    private LocalDateTime createdAt = LocalDateTime.now();
    private boolean finalized = false;
    private LocalDateTime endedAt;
    private List<StudentEntry> students = new ArrayList<>();

    @Data
    public static class StudentEntry {
        private String student_id;
        private String student_name;
        private boolean present = false;
        private LocalDateTime marked_at;
    }
}
