package com.attendance.controller;

import com.attendance.model.AttendanceSession;
import com.attendance.model.Student;
import com.attendance.repository.AttendanceSessionRepository;
import com.attendance.repository.StudentRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.client.RestTemplate;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.stream.Collectors;

@RestController
@RequestMapping("/api/attendance")
public class AttendanceController {

    @Autowired private AttendanceSessionRepository sessionRepo;
    @Autowired private StudentRepository studentRepo;
    @Autowired private RestTemplate restTemplate;

    @Value("${face.service.url:http://localhost:8000}")
    private String faceServiceUrl;

    @Value("${face.threshold:0.40}")
    private double threshold;

    // ── CREATE SESSION ───────────────────────────────────────────
    @PostMapping("/create_session")
    public ResponseEntity<Map<String, Object>> createSession(@RequestBody Map<String, Object> body) {
        AttendanceSession session = new AttendanceSession();
        session.setDate((String) body.get("date"));
        session.setSubject((String) body.get("subject"));
        session.setDepartment((String) body.get("department"));
        session.setYear((String) body.get("year"));
        session.setDivision((String) body.get("division"));

        // Preload students for this class
        List<Student> students = getStudentsForSession(session);
        for (Student s : students) {
            AttendanceSession.StudentEntry entry = new AttendanceSession.StudentEntry();
            entry.setStudent_id(s.getStudentId());
            entry.setStudent_name(s.getStudentName());
            entry.setPresent(false);
            session.getStudents().add(entry);
        }

        AttendanceSession saved = sessionRepo.save(session);

        return ResponseEntity.ok(Map.of(
            "session_id", saved.getId(),
            "students_count", session.getStudents().size()
        ));
    }

    // ── MARK ATTENDANCE (calls Python face service) ──────────────
    @PostMapping("/real-mark")
    public ResponseEntity<Map<String, Object>> markAttendance(@RequestBody Map<String, Object> body) {
        String sessionId = (String) body.get("session_id");
        String imageB64  = (String) body.get("image");

        if (sessionId == null || imageB64 == null) {
            return ResponseEntity.badRequest().body(Map.of("error", "Missing session_id or image"));
        }

        Optional<AttendanceSession> sessionOpt = sessionRepo.findById(sessionId);
        if (sessionOpt.isEmpty()) {
            return ResponseEntity.status(404).body(Map.of("error", "Session not found"));
        }

        AttendanceSession session = sessionOpt.get();
        if (session.isFinalized()) {
            return ResponseEntity.badRequest().body(Map.of("error", "Session already finalized"));
        }

        // Get already-present student IDs
        Set<String> alreadyPresent = session.getStudents().stream()
            .filter(AttendanceSession.StudentEntry::isPresent)
            .map(AttendanceSession.StudentEntry::getStudent_id)
            .collect(Collectors.toSet());

        // Call Python face service for recognition
        Map<String, Object> recognitionResult;
        try {
            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(MediaType.APPLICATION_JSON);
            Map<String, Object> payload = Map.of("image", imageB64, "threshold", threshold);
            HttpEntity<Map<String, Object>> request = new HttpEntity<>(payload, headers);

            ResponseEntity<Map> faceRes = restTemplate.postForEntity(
                faceServiceUrl + "/recognize", request, Map.class);

            recognitionResult = faceRes.getBody();
        } catch (Exception e) {
            return ResponseEntity.status(503).body(Map.of("error", "Face service unavailable: " + e.getMessage()));
        }

        List<Map<String, Object>> faces = (List<Map<String, Object>>) recognitionResult.get("faces");
        List<Map<String, Object>> results = new ArrayList<>();

        if (faces != null) {
            for (Map<String, Object> face : faces) {
                Map<String, Object> match = (Map<String, Object>) face.get("match");
                if (match == null) {
                    results.add(Map.of("match", "null", "status", "no_match", "box", face.get("box")));
                    continue;
                }

                String studentId   = (String) match.get("user_id");
                String studentName = (String) match.get("name");

                if (alreadyPresent.contains(studentId)) {
                    results.add(Map.of(
                        "match", match, "status", "duplicate",
                        "message", studentName + " already marked present",
                        "box", face.getOrDefault("box", List.of())
                    ));
                    continue;
                }

                // Mark present in session
                session.getStudents().stream()
                    .filter(e -> studentId.equals(e.getStudent_id()))
                    .findFirst()
                    .ifPresentOrElse(e -> {
                        e.setPresent(true);
                        e.setMarked_at(LocalDateTime.now());
                    }, () -> {
                        AttendanceSession.StudentEntry newEntry = new AttendanceSession.StudentEntry();
                        newEntry.setStudent_id(studentId);
                        newEntry.setStudent_name(studentName);
                        newEntry.setPresent(true);
                        newEntry.setMarked_at(LocalDateTime.now());
                        session.getStudents().add(newEntry);
                    });

                alreadyPresent.add(studentId);
                sessionRepo.save(session);

                results.add(Map.of(
                    "match", match,
                    "distance", face.getOrDefault("distance", 0),
                    "confidence", face.getOrDefault("confidence", 0),
                    "status", "marked_present",
                    "message", studentName + " marked present",
                    "box", face.getOrDefault("box", List.of())
                ));
            }
        }

        return ResponseEntity.ok(Map.of(
            "message", "Recognition processed",
            "faces", results,
            "session_info", Map.of(
                "session_id", sessionId,
                "total_present_now", alreadyPresent.size()
            )
        ));
    }

    // ── END SESSION ──────────────────────────────────────────────
    @PostMapping("/end_session")
    public ResponseEntity<Map<String, Object>> endSession(@RequestBody Map<String, Object> body) {
        String sessionId = (String) body.get("session_id");
        if (sessionId == null) {
            return ResponseEntity.badRequest().body(Map.of("error", "Missing session_id"));
        }

        Optional<AttendanceSession> sessionOpt = sessionRepo.findById(sessionId);
        if (sessionOpt.isEmpty()) {
            return ResponseEntity.status(404).body(Map.of("error", "Session not found"));
        }

        AttendanceSession session = sessionOpt.get();
        Set<String> presentIds = session.getStudents().stream()
            .filter(AttendanceSession.StudentEntry::isPresent)
            .map(AttendanceSession.StudentEntry::getStudent_id)
            .collect(Collectors.toSet());

        // Add absent students not yet in session
        List<Student> allStudents = getStudentsForSession(session);
        int absentCount = 0;
        for (Student s : allStudents) {
            if (!presentIds.contains(s.getStudentId())) {
                boolean alreadyInSession = session.getStudents().stream()
                    .anyMatch(e -> s.getStudentId().equals(e.getStudent_id()));
                if (!alreadyInSession) {
                    AttendanceSession.StudentEntry absent = new AttendanceSession.StudentEntry();
                    absent.setStudent_id(s.getStudentId());
                    absent.setStudent_name(s.getStudentName());
                    absent.setPresent(false);
                    session.getStudents().add(absent);
                }
                absentCount++;
            }
        }

        session.setFinalized(true);
        session.setEndedAt(LocalDateTime.now());
        sessionRepo.save(session);

        return ResponseEntity.ok(Map.of(
            "success", true,
            "statistics", Map.of(
                "present_count", presentIds.size(),
                "absent_count", absentCount,
                "total_students", allStudents.size()
            )
        ));
    }

    // ── GET ATTENDANCE ───────────────────────────────────────────
    @GetMapping("")
    public ResponseEntity<Map<String, Object>> getAttendance(
            @RequestParam(required = false) String date,
            @RequestParam(required = false) String department,
            @RequestParam(required = false) String year,
            @RequestParam(required = false) String division,
            @RequestParam(required = false) String subject,
            @RequestParam(required = false) String student_id) {

        try {
            Optional<AttendanceSession> sessionOpt = sessionRepo
                .findByDateAndDepartmentAndYearAndDivisionAndSubject(date, department, year, division, subject);

            Map<String, String> sessionPresence = new HashMap<>();
            Map<String, LocalDateTime> sessionMarkedAt = new HashMap<>();

            if (sessionOpt.isPresent()) {
                for (AttendanceSession.StudentEntry e : sessionOpt.get().getStudents()) {
                    sessionPresence.put(e.getStudent_id(), e.isPresent() ? "present" : "absent");
                    sessionMarkedAt.put(e.getStudent_id(), e.getMarked_at());
                }
            }

            // Get roster
            List<Student> roster = getStudentsByFilter(department, year, division);
            List<Map<String, Object>> attendanceList = new ArrayList<>();

            for (Student s : roster) {
                String sid = s.getStudentId();
                if (student_id != null && !student_id.equals(sid)) continue;

                String status = sessionPresence.getOrDefault(sid, "absent");
                LocalDateTime markedAt = sessionMarkedAt.get(sid);

                Map<String, Object> row = new HashMap<>();
                row.put("studentId", sid);
                row.put("studentName", s.getStudentName());
                row.put("date", date);
                row.put("subject", subject);
                row.put("department", department);
                row.put("year", year);
                row.put("division", division);
                row.put("status", status);
                row.put("markedAt", markedAt != null ? markedAt.toString() : null);
                attendanceList.add(row);
            }

            long total = roster.size();
            long present = attendanceList.stream().filter(r -> "present".equals(r.get("status"))).count();
            long absent = total - present;
            double rate = total > 0 ? Math.round((present * 100.0 / total) * 10.0) / 10.0 : 0;

            return ResponseEntity.ok(Map.of(
                "success", true,
                "attendance", attendanceList,
                "stats", Map.of(
                    "totalStudents", total,
                    "presentToday", present,
                    "absentToday", absent,
                    "attendanceRate", rate
                )
            ));

        } catch (Exception e) {
            return ResponseEntity.status(500).body(Map.of("success", false, "error", e.getMessage()));
        }
    }

    // ── EXPORT ───────────────────────────────────────────────────
    @GetMapping("/export")
    public ResponseEntity<Map<String, Object>> exportAttendance(
            @RequestParam(required = false) String date,
            @RequestParam(required = false) String department,
            @RequestParam(required = false) String year,
            @RequestParam(required = false) String division,
            @RequestParam(required = false) String subject) {

        try {
            Optional<AttendanceSession> sessionOpt = sessionRepo
                .findByDateAndDepartmentAndYearAndDivisionAndSubject(date, department, year, division, subject);

            Set<String> presentIds = new HashSet<>();
            if (sessionOpt.isPresent()) {
                sessionOpt.get().getStudents().stream()
                    .filter(AttendanceSession.StudentEntry::isPresent)
                    .forEach(e -> presentIds.add(e.getStudent_id()));
            }

            List<Student> students = getStudentsByFilter(department, year, division);
            List<Map<String, Object>> exportData = new ArrayList<>();

            for (Student s : students) {
                exportData.add(Map.of(
                    "studentId", s.getStudentId(),
                    "name", s.getStudentName(),
                    "subject", subject != null ? subject : "N/A",
                    "date", date != null ? date : "N/A",
                    "status", presentIds.contains(s.getStudentId()) ? "present" : "absent"
                ));
            }

            return ResponseEntity.ok(Map.of("success", true, "data", exportData));

        } catch (Exception e) {
            return ResponseEntity.status(500).body(Map.of("success", false, "error", e.getMessage()));
        }
    }

    // ── DEMO RECOGNIZE (forwards to Python face service) ─────────
    @PostMapping("/../../api/demo/recognize")  // handled separately below
    public void dummy() {}

    // ── Helpers ──────────────────────────────────────────────────
    private List<Student> getStudentsForSession(AttendanceSession session) {
        return getStudentsByFilter(session.getDepartment(), session.getYear(), session.getDivision());
    }

    private List<Student> getStudentsByFilter(String dept, String year, String div) {
        if (dept != null && year != null && div != null) {
            return studentRepo.findByDepartmentAndYearAndDivision(dept, year, div);
        }
        if (dept != null) {
            return studentRepo.findByDepartment(dept);
        }
        return studentRepo.findAll();
    }
}
