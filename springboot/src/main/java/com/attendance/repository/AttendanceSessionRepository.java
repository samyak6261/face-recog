package com.attendance.repository;

import com.attendance.model.AttendanceSession;
import org.springframework.data.mongodb.repository.MongoRepository;

import java.util.Optional;

public interface AttendanceSessionRepository extends MongoRepository<AttendanceSession, String> {
    Optional<AttendanceSession> findByDateAndDepartmentAndYearAndDivisionAndSubject(
        String date, String dept, String year, String div, String subject);
}
