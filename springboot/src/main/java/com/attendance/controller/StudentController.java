package com.attendance.controller;

import com.attendance.model.Student;
import com.attendance.repository.StudentRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.client.RestTemplate;

import java.util.*;

@RestController
public class StudentController {

    @Autowired private StudentRepository studentRepo;
    @Autowired private RestTemplate restTemplate;

    @Value("${face.service.url:http://localhost:8000}")
    private String faceServiceUrl;

    // ── REGISTER STUDENT ────────────────────────────────────────
    @PostMapping("/api/register-student")
    public ResponseEntity<Map<String, Object>> registerStudent(@RequestBody Map<String, Object> body) {
        Map<String, Object> res = new HashMap<>();

        String[] required = {"studentName", "studentId", "department", "year",
                             "division", "semester", "email", "phoneNumber", "images"};
        for (String f : required) {
            if (body.get(f) == null || body.get(f).toString().isBlank()) {
                res.put("success", false);
                res.put("error", f + " is required");
                return ResponseEntity.badRequest().body(res);
            }
        }

        String studentId = (String) body.get("studentId");
        String email     = (String) body.get("email");

        if (studentRepo.existsByStudentId(studentId)) {
            res.put("success", false);
            res.put("error", "Student ID already exists");
            return ResponseEntity.badRequest().body(res);
        }
        if (studentRepo.existsByEmail(email)) {
            res.put("success", false);
            res.put("error", "Email already registered");
            return ResponseEntity.badRequest().body(res);
        }

        List<?> images = (List<?>) body.get("images");
        if (images == null || images.size() != 5) {
            res.put("success", false);
            res.put("error", "Exactly 5 images required");
            return ResponseEntity.badRequest().body(res);
        }

        // Call Python face service to extract embeddings
        List<List<Double>> embeddings;
        try {
            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(MediaType.APPLICATION_JSON);
            Map<String, Object> payload = new HashMap<>();
            payload.put("images", images);
            HttpEntity<Map<String, Object>> request = new HttpEntity<>(payload, headers);

            ResponseEntity<Map> faceRes = restTemplate.postForEntity(
                faceServiceUrl + "/extract-embeddings", request, Map.class);

            if (faceRes.getBody() == null || !Boolean.TRUE.equals(faceRes.getBody().get("success"))) {
                res.put("success", false);
                res.put("error", faceRes.getBody() != null ? faceRes.getBody().get("error") : "Face service error");
                return ResponseEntity.status(500).body(res);
            }

            embeddings = (List<List<Double>>) faceRes.getBody().get("embeddings");

        } catch (Exception e) {
            res.put("success", false);
            res.put("error", "Face service unavailable: " + e.getMessage());
            return ResponseEntity.status(503).body(res);
        }

        Student student = new Student();
        student.setStudentId(studentId);
        student.setStudentName((String) body.get("studentName"));
        student.setDepartment((String) body.get("department"));
        student.setYear((String) body.get("year"));
        student.setDivision((String) body.get("division"));
        student.setSemester((String) body.get("semester"));
        student.setEmail(email);
        student.setPhoneNumber((String) body.get("phoneNumber"));
        student.setEmbeddings(embeddings);
        student.setFaceRegistered(true);

        Student saved = studentRepo.save(student);

        res.put("success", true);
        res.put("studentId", studentId);
        res.put("record_id", saved.getId());
        return ResponseEntity.ok(res);
    }

    // ── GET STUDENTS (student sees own record) ───────────────────
    @GetMapping("/api/students")
    public ResponseEntity<Map<String, Object>> getStudents(
            @RequestHeader(value = "X-User-Email", required = false) String userEmail,
            @RequestHeader(value = "X-User-Type", defaultValue = "student") String userType,
            @RequestParam(required = false) String user_email,
            @RequestParam(required = false) String department,
            @RequestParam(required = false) String year,
            @RequestParam(required = false) String search) {

        Map<String, Object> res = new HashMap<>();
        String email = userEmail != null ? userEmail : user_email;

        if (email == null) {
            res.put("success", false);
            res.put("error", "User email required");
            return ResponseEntity.status(401).body(res);
        }

        if ("teacher".equals(userType)) {
            res.put("success", false);
            res.put("error", "Teachers should use /api/admin/students endpoint");
            return ResponseEntity.badRequest().body(res);
        }

        // Student: return only their own record
        List<Student> students = studentRepo.findByEmail(email,
            org.springframework.data.domain.Sort.by("studentName"));

        List<Map<String, Object>> result = new ArrayList<>();
        for (Student s : students) {
            result.add(studentToMap(s));
        }

        res.put("success", true);
        res.put("students", result);
        res.put("count", result.size());
        return ResponseEntity.ok(res);
    }

    // ── GET SINGLE STUDENT ───────────────────────────────────────
    @GetMapping("/api/students/{id}")
    public ResponseEntity<Map<String, Object>> getStudent(
            @PathVariable String id,
            @RequestHeader(value = "X-User-Email", required = false) String userEmail) {

        Optional<Student> opt = studentRepo.findById(id);
        if (opt.isEmpty()) {
            opt = studentRepo.findByStudentId(id);
        }

        if (opt.isEmpty()) {
            return ResponseEntity.status(404).body(Map.of("success", false, "error", "Student not found"));
        }

        Map<String, Object> res = new HashMap<>();
        res.put("success", true);
        res.put("student", studentToMap(opt.get()));
        return ResponseEntity.ok(res);
    }

    // ── UPDATE STUDENT ───────────────────────────────────────────
    @PutMapping("/api/students/{id}")
    public ResponseEntity<Map<String, Object>> updateStudent(
            @PathVariable String id,
            @RequestBody Map<String, Object> body,
            @RequestHeader(value = "X-User-Email", required = false) String userEmail) {

        Optional<Student> opt = studentRepo.findById(id);
        if (opt.isEmpty()) {
            return ResponseEntity.status(404).body(Map.of("success", false, "error", "Student not found"));
        }

        Student student = opt.get();

        if (body.containsKey("studentName")) student.setStudentName((String) body.get("studentName"));
        if (body.containsKey("department"))  student.setDepartment((String) body.get("department"));
        if (body.containsKey("year"))        student.setYear((String) body.get("year"));
        if (body.containsKey("division"))    student.setDivision((String) body.get("division"));
        if (body.containsKey("semester"))    student.setSemester((String) body.get("semester"));
        if (body.containsKey("phoneNumber")) student.setPhoneNumber((String) body.get("phoneNumber"));
        student.setUpdatedAt(System.currentTimeMillis() / 1000);

        studentRepo.save(student);

        Map<String, Object> res = new HashMap<>();
        res.put("success", true);
        res.put("message", "Student updated successfully");
        res.put("student", studentToMap(student));
        return ResponseEntity.ok(res);
    }

    // ── ADMIN: ALL STUDENTS ──────────────────────────────────────
    @GetMapping("/api/admin/students")
    public ResponseEntity<Map<String, Object>> getAllStudents(
            @RequestParam(required = false) String department,
            @RequestParam(required = false) String year,
            @RequestParam(required = false) String search) {

        List<Student> students = studentRepo.findAll();
        List<Map<String, Object>> result = new ArrayList<>();

        for (Student s : students) {
            if (department != null && !department.equals(s.getDepartment())) continue;
            if (year != null && !year.equals(s.getYear())) continue;
            if (search != null && !search.isBlank()) {
                boolean match = (s.getStudentName() != null && s.getStudentName().toLowerCase().contains(search.toLowerCase()))
                             || (s.getStudentId() != null && s.getStudentId().toLowerCase().contains(search.toLowerCase()));
                if (!match) continue;
            }
            result.add(studentToMap(s));
        }

        Map<String, Object> res = new HashMap<>();
        res.put("success", true);
        res.put("students", result);
        res.put("count", result.size());
        return ResponseEntity.ok(res);
    }

    // ── TEACHER: SEARCH STUDENTS ─────────────────────────────────
    @GetMapping("/api/teacher/students/search")
    public ResponseEntity<Map<String, Object>> searchStudents(
            @RequestParam(required = false) String department,
            @RequestParam(required = false) String year,
            @RequestParam(required = false) String division,
            @RequestParam(required = false) String search) {

        List<Student> all = studentRepo.findAll();
        List<Map<String, Object>> result = new ArrayList<>();

        for (Student s : all) {
            if (department != null && !department.isBlank() && !department.equals(s.getDepartment())) continue;
            if (year != null && !year.isBlank() && !year.equals(s.getYear())) continue;
            if (division != null && !division.isBlank() && !division.equals(s.getDivision())) continue;
            if (search != null && !search.isBlank()) {
                boolean match = (s.getStudentName() != null && s.getStudentName().toLowerCase().contains(search.toLowerCase()))
                             || (s.getStudentId() != null && s.getStudentId().toLowerCase().contains(search.toLowerCase()));
                if (!match) continue;
            }
            result.add(studentToMap(s));
        }

        return ResponseEntity.ok(Map.of("success", true, "students", result, "count", result.size()));
    }

    // ── TEACHER: UPDATE STUDENT ──────────────────────────────────
    @PutMapping("/api/teacher/student/{id}")
    public ResponseEntity<Map<String, Object>> teacherUpdateStudent(
            @PathVariable String id,
            @RequestBody Map<String, Object> body) {
        return updateStudent(id, body, null);
    }

    // ── COUNT + DEPARTMENTS ──────────────────────────────────────
    @GetMapping("/api/students/count")
    public ResponseEntity<Map<String, Object>> count() {
        return ResponseEntity.ok(Map.of("success", true, "count", studentRepo.count()));
    }

    @GetMapping("/api/students/departments")
    public ResponseEntity<Map<String, Object>> departments() {
        List<String> depts = studentRepo.findAll().stream()
            .map(Student::getDepartment).filter(Objects::nonNull).distinct().sorted().toList();
        return ResponseEntity.ok(Map.of("success", true, "departments", depts, "count", depts.size()));
    }

    // ── Helper ───────────────────────────────────────────────────
    private Map<String, Object> studentToMap(Student s) {
        Map<String, Object> m = new HashMap<>();
        m.put("_id", s.getId());
        m.put("studentId", s.getStudentId());
        m.put("studentName", s.getStudentName());
        m.put("department", s.getDepartment());
        m.put("year", s.getYear());
        m.put("division", s.getDivision());
        m.put("semester", s.getSemester());
        m.put("email", s.getEmail());
        m.put("phoneNumber", s.getPhoneNumber());
        m.put("status", s.getStatus());
        m.put("faceRegistered", s.isFaceRegistered());
        return m;
    }
}
