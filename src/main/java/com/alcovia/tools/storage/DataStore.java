package com.alcovia.tools.storage;

import com.alcovia.tools.model.Coach;
import com.alcovia.tools.model.Faq;
import com.alcovia.tools.model.Meta;
import com.alcovia.tools.model.Parent;
import com.alcovia.tools.model.ProgressLog;
import com.alcovia.tools.model.Roadmap;
import com.alcovia.tools.model.SessionRecord;
import com.alcovia.tools.model.Student;

import java.util.List;
import java.util.Optional;

/**
 * Persistence abstraction over the Alcovia dataset. The JSON implementation is
 * intentionally interchangeable with a relational implementation (e.g. PostgreSQL).
 */
public interface DataStore {

    List<Student> findStudents();

    Optional<Student> findStudent(String studentId);

    List<Parent> findParents();

    Optional<Parent> findParent(String parentId);

    List<Coach> findCoaches();

    Optional<Coach> findCoach(String coachId);

    Optional<Roadmap> findRoadmap(String studentId);

    List<SessionRecord> findSessions();

    Optional<SessionRecord> findSession(String sessionId);

    void saveSessions(List<SessionRecord> sessions);

    List<ProgressLog> findProgressLogs();

    List<Faq> findFaqs();

    Meta loadMeta();

    void reset();
}
