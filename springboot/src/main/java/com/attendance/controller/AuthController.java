package com.attendance.controller;

import com.attendance.model.AuthUser;
import com.attendance.model.Student;
import com.attendance.repository.AuthUserRepository;
import com.attendance.repository.StudentRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.bind.annotation.*;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

@RestController
@RequestMapping("/api")
public class AuthController {

    @Autowired private AuthUserRepository authUserRepo;
    @Autowired private StudentRepository studentRepo;
    @Autowired private PasswordEncoder passwordEncoder;

    // ── SIGNUP ──────────────────────────────────────────────────
    @PostMapping("/signup")
    public ResponseEntity<Map<String, Object>> signup(@RequestBody Map<String, Object> body) {
        Map<String, Object> res = new HashMap<>();

        String username = (String) body.get("username");
        String email    = (String) body.get("email");
        String password = (String) body.get("password");
        String userType = (String) body.getOrDefault("userType", "student");

        if (username == null || email == null || password == null) {
            res.put("success", false);
            res.put("error", "All fields required");
            return ResponseEntity.badRequest().body(res);
        }

        // Teacher requires employeeId
        String employeeId = (String) body.get("employeeId");
        if ("teacher".equals(userType) && (employeeId == null || employeeId.isBlank())) {
            res.put("success", false);
            res.put("error", "Employee ID required for teachers");
            return ResponseEntity.badRequest().body(res);
        }

        // Check duplicate email (same userType collection via field)
        Optional<AuthUser> existing = authUserRepo.findByEmail(email);
        if (existing.isPresent() && userType.equals(existing.get().getUserType())) {
            res.put("success", false);
            res.put("error", "Email already registered as " + userType);
            return ResponseEntity.badRequest().body(res);
        }

        AuthUser user = new AuthUser();
        user.setUsername(username);
        user.setEmail(email);
        user.setPassword(passwordEncoder.encode(password));
        user.setUserType(userType);
        user.setStatus("active");

        if ("teacher".equals(userType)) {
            user.setEmployeeId(employeeId);
            user.setDepartment((String) body.get("department"));
            user.setRole("teacher");
        }

        authUserRepo.save(user);

        res.put("success", true);
        res.put("message", capitalize(userType) + " registered successfully");
        return ResponseEntity.ok(res);
    }

    // ── SIGNIN ──────────────────────────────────────────────────
    @PostMapping("/signin")
    public ResponseEntity<Map<String, Object>> signin(@RequestBody Map<String, Object> body) {
        Map<String, Object> res = new HashMap<>();

        String email    = (String) body.get("email");
        String password = (String) body.get("password");
        String userType = (String) body.getOrDefault("userType", "student");

        if (email == null || password == null) {
            res.put("success", false);
            res.put("error", "Email and password required");
            return ResponseEntity.badRequest().body(res);
        }

        // Find user by email AND userType
        Optional<AuthUser> userOpt = authUserRepo.findByEmail(email);
        if (userOpt.isEmpty() || !userType.equals(userOpt.get().getUserType())) {
            res.put("success", false);
            res.put("error", "No " + userType + " account found with this email");
            return ResponseEntity.status(401).body(res);
        }

        AuthUser user = userOpt.get();

        if (!passwordEncoder.matches(password, user.getPassword())) {
            res.put("success", false);
            res.put("error", "Invalid password");
            return ResponseEntity.status(401).body(res);
        }

        if ("inactive".equals(user.getStatus())) {
            res.put("success", false);
            res.put("error", "Account deactivated. Contact administrator.");
            return ResponseEntity.status(401).body(res);
        }

        // Build user info
        Map<String, Object> userInfo = new HashMap<>();
        userInfo.put("_id", user.getId());
        userInfo.put("username", user.getUsername());
        userInfo.put("email", user.getEmail());
        userInfo.put("userType", userType);
        userInfo.put("role", userType);

        if ("teacher".equals(userType)) {
            userInfo.put("employeeId", user.getEmployeeId());
            userInfo.put("department", user.getDepartment());
            userInfo.put("name", user.getUsername());
        } else {
            // Attach student record if exists
            studentRepo.findByEmail(email).ifPresent(s -> {
                userInfo.put("studentId", s.getStudentId());
                userInfo.put("studentName", s.getStudentName());
                userInfo.put("department", s.getDepartment());
                userInfo.put("hasStudentRecord", true);
            });
        }

        res.put("success", true);
        res.put("message", "Signed in successfully as " + userType);
        res.put("user", userInfo);
        res.put("userType", userType);
        return ResponseEntity.ok(res);
    }

    // ── LOGOUT ──────────────────────────────────────────────────
    @PostMapping("/logout")
    public ResponseEntity<Map<String, Object>> logout() {
        return ResponseEntity.ok(Map.of("success", true, "message", "Logged out successfully"));
    }

    // ── PROFILE ─────────────────────────────────────────────────
    @GetMapping("/user/profile")
    public ResponseEntity<Map<String, Object>> profile(
            @RequestHeader(value = "X-User-Email", required = false) String email,
            @RequestHeader(value = "X-User-Type", defaultValue = "student") String userType) {

        if (email == null) {
            return ResponseEntity.status(401).body(Map.of("success", false, "error", "Authentication required"));
        }

        Optional<AuthUser> userOpt = authUserRepo.findByEmail(email);
        if (userOpt.isEmpty()) {
            return ResponseEntity.status(404).body(Map.of("success", false, "error", "User not found"));
        }

        AuthUser user = userOpt.get();
        Map<String, Object> u = new HashMap<>();
        u.put("_id", user.getId());
        u.put("username", user.getUsername());
        u.put("email", user.getEmail());
        u.put("userType", user.getUserType());

        return ResponseEntity.ok(Map.of("success", true, "user", u));
    }

    private String capitalize(String s) {
        if (s == null || s.isEmpty()) return s;
        return s.substring(0, 1).toUpperCase() + s.substring(1);
    }
}
