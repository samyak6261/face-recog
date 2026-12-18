package com.attendance.model;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

@Data
@Document
public class AuthUser {
    @Id
    private String id;
    private String username;
    private String email;
    private String password;
    private String userType; // "student" or "teacher"
    private String status = "active";
    private String employeeId;
    private String department;
    private String role;
    private long createdAt = System.currentTimeMillis() / 1000;
}
