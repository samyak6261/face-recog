package com.attendance.model;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

import java.util.List;

@Data
@Document(collection = "students")
public class Student {
    @Id
    private String id;
    private String studentId;
    private String studentName;
    private String department;
    private String year;
    private String division;
    private String semester;
    private String email;
    private String phoneNumber;
    private String status = "active";
    private List<List<Double>> embeddings;
    private boolean faceRegistered = false;
    private long createdAt = System.currentTimeMillis() / 1000;
    private long updatedAt = System.currentTimeMillis() / 1000;
}
