package com.campuscore.teamup;

import jakarta.servlet.http.HttpSession;
import java.sql.PreparedStatement;
import java.sql.Statement;
import java.util.*;
import org.springframework.boot.SpringApplication;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;

@SpringBootApplication
@Controller
public class TeamUpApplication {
    public static void main(String[] a) { SpringApplication.run(TeamUpApplication.class, a); }

    private final JdbcTemplate db;
    private final BCryptPasswordEncoder enc = new BCryptPasswordEncoder();
    private final String adminEmail;
    TeamUpApplication(JdbcTemplate db, @Value("${teamup.admin-email:admin@teamup.local}") String adminEmail) { this.db = db; this.adminEmail = adminEmail; }

    // adds columns to databases created by an earlier version of the project
    @jakarta.annotation.PostConstruct
    void migrate() {
        addColumn("team_request", "skills_text", "VARCHAR(255) NULL");
        addColumn("team_request", "occ_no", "INT NULL");
        addColumn("users", "degree", "VARCHAR(150) NULL");
    }
    void addColumn(String table, String column, String ddl) {
        Integer n = db.queryForObject("SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name=? AND column_name=?", Integer.class, table, column);
        if (n != null && n == 0) db.execute("ALTER TABLE " + table + " ADD COLUMN " + column + " " + ddl);
    }

    @ModelAttribute("admin")
    boolean adminFlag(HttpSession s) { return isAdmin(s); }
    boolean isAdmin(HttpSession s) {
        Integer u = uid(s);
        return u != null && db.queryForList("SELECT role FROM users WHERE id=? AND role='ADMIN'", String.class, u).size() > 0;
    }

    // -1 = logged out; otherwise number of unread notifications (shown in the menu)
    @ModelAttribute("unread")
    int unread(HttpSession s) {
        Integer u = uid(s);
        return u == null ? -1 : db.queryForObject("SELECT COUNT(*) FROM notification WHERE user_id=? AND is_read=0", Integer.class, u);
    }
    Integer uid(HttpSession s) { return (Integer) s.getAttribute("uid"); }
    void notifyUser(int user, String msg) { db.update("INSERT INTO notification(user_id,message) VALUES(?,?)", user, msg); }
    Set<String> set(String sql, int id) { return new HashSet<>(db.queryForList(sql, String.class, id)); }
    static final String SQL_COURSES = "SELECT course_code FROM user_course WHERE user_id=?";
    static final String SQL_SKILLS = "SELECT s.name FROM user_skill us JOIN skills s ON s.id=us.skill_id WHERE us.user_id=?";
    static final String SQL_SLOTS = "SELECT CONCAT(day_name,'-',part_name) FROM availability WHERE user_id=?";

    // normalises a typed course ID (e.g. " wix 2002 " -> WIX2002); returns null if it does not look like a course ID
    String cleanCourse(String c) {
        if (c == null) return null;
        c = c.trim().toUpperCase().replaceAll("\\s+", "");
        return c.matches("[A-Z]{2,4}[0-9]{3,4}[A-Z]?") ? c : null;
    }

    // ---------- account ----------
    @GetMapping("/") String home(HttpSession s) { return uid(s) == null ? "redirect:/login" : "redirect:/requests"; }
    @GetMapping("/login") String loginForm() { return "login"; }
    @PostMapping("/login")
    String login(@RequestParam String email, @RequestParam String password, HttpSession s, Model m) {
        List<Map<String, Object>> r = db.queryForList("SELECT id,password_hash FROM users WHERE email=?", email.trim().toLowerCase());
        if (r.isEmpty() || !enc.matches(password, (String) r.get(0).get("password_hash"))) {
            m.addAttribute("error", "Wrong email or password."); return "login";
        }
        s.setAttribute("uid", r.get(0).get("id")); return "redirect:/requests";
    }
    @GetMapping("/register") String registerForm() { return "register"; }
    @PostMapping("/register")
    String register(@RequestParam String name, @RequestParam String email, @RequestParam String password, HttpSession s, Model m) {
        email = email.trim().toLowerCase();
        if (password.length() < 6) { m.addAttribute("error", "Password must be at least 6 characters."); return "register"; }
        if (db.queryForObject("SELECT COUNT(*) FROM users WHERE email=?", Integer.class, email) > 0) {
            m.addAttribute("error", "This email is already registered."); return "register";
        }
        db.update("INSERT INTO users(name,email,password_hash,role) VALUES(?,?,?,?)", name.trim(), email, enc.encode(password), email.equals(adminEmail.toLowerCase()) ? "ADMIN" : "STUDENT");
        s.setAttribute("uid", db.queryForObject("SELECT id FROM users WHERE email=?", Integer.class, email));
        return "redirect:/profile";
    }
    @GetMapping("/logout") String logout(HttpSession s) { s.invalidate(); return "redirect:/login"; }

    // ---------- profile ----------
    @GetMapping("/profile")
    String profile(HttpSession s, Model m) {
        Integer u = uid(s); if (u == null) return "redirect:/login";
        m.addAttribute("me", db.queryForMap("SELECT name,email,degree FROM users WHERE id=?", u));
        m.addAttribute("courses", db.queryForList("SELECT code FROM courses ORDER BY code", String.class));
        m.addAttribute("skills", db.queryForList("SELECT id,name FROM skills ORDER BY name"));
        m.addAttribute("myCourses", set(SQL_COURSES, u));
        m.addAttribute("myCourseList", db.queryForList("SELECT course_code FROM user_course WHERE user_id=? ORDER BY course_code", String.class, u));
        m.addAttribute("mySkills", db.queryForList("SELECT skill_id FROM user_skill WHERE user_id=?", Integer.class, u));
        m.addAttribute("mySlots", set(SQL_SLOTS, u));
        m.addAttribute("days", List.of("Mon", "Tue", "Wed", "Thu", "Fri"));
        m.addAttribute("parts", List.of("AM", "PM", "Eve")); m.addAttribute("occs", List.of(1, 2, 3, 4));
        return "profile";
    }
    @PostMapping("/profile")
    String saveProfile(@RequestParam String name, @RequestParam(defaultValue = "") String degree,
                       @RequestParam(required = false) List<Integer> skill, @RequestParam(required = false) List<String> slot, HttpSession s) {
        Integer u = uid(s); if (u == null) return "redirect:/login";
        db.update("UPDATE users SET name=?,degree=? WHERE id=?", name.trim(), degree.trim(), u);
        db.update("DELETE FROM user_skill WHERE user_id=?", u);
        db.update("DELETE FROM availability WHERE user_id=?", u);
        if (skill != null) for (int k : skill) db.update("INSERT INTO user_skill VALUES(?,?)", u, k);
        if (slot != null) for (String x : slot) { String[] p = x.split("-"); db.update("INSERT INTO availability VALUES(?,?,?)", u, p[0], p[1]); }
        return "redirect:/profile?saved";
    }

    @PostMapping("/profile/course/add")
    String addCourse(@RequestParam String course, HttpSession s) {
        Integer u = uid(s); if (u == null) return "redirect:/login";
        String c = cleanCourse(course);
        if (c == null) return "redirect:/profile?msg=badcourse";
        db.update("INSERT IGNORE INTO courses(code) VALUES(?)", c);   // new course IDs are saved for everyone to pick later
        db.update("INSERT IGNORE INTO user_course VALUES(?,?)", u, c);
        return "redirect:/profile";
    }
    @PostMapping("/profile/course/remove")
    String removeCourse(@RequestParam String course, HttpSession s) {
        Integer u = uid(s); if (u == null) return "redirect:/login";
        db.update("DELETE FROM user_course WHERE user_id=? AND course_code=?", u, course);
        return "redirect:/profile";
    }

    // ---------- team requests ----------
    @GetMapping("/requests")
    String requests(@RequestParam(defaultValue = "") String type, @RequestParam(defaultValue = "") String course,
                    @RequestParam(defaultValue = "0") int skill, HttpSession s, Model m) {
        Integer u = uid(s); if (u == null) return "redirect:/login";
        if (type.equals("Hackathon")) course = "";
        m.addAttribute("list", db.queryForList(
            "SELECT r.*,u.name poster,COALESCE((SELECT GROUP_CONCAT(k.name SEPARATOR ', ') FROM request_skill rs JOIN skills k ON k.id=rs.skill_id WHERE rs.request_id=r.id),r.skills_text) skills,"
            + "(SELECT a.status FROM application a WHERE a.request_id=r.id AND a.applicant_id=?) my_status,"
            + "(SELECT COUNT(*) FROM application c WHERE c.request_id=r.id AND c.status='APPROVED') approved "
            + "FROM team_request r JOIN users u ON u.id=r.poster_id WHERE r.status='OPEN' "
            + "AND (?='' OR r.type=?) AND (?='' OR r.course_code=?) "
            + "AND (?=0 OR EXISTS(SELECT 1 FROM request_skill x WHERE x.request_id=r.id AND x.skill_id=?) OR r.skills_text LIKE CONCAT('%',(SELECT name FROM skills WHERE id=?),'%')) ORDER BY r.created_at DESC",
            u, type, type, course, course, skill, skill, skill));
        m.addAttribute("meId", u);
        m.addAttribute("courses", db.queryForList("SELECT code FROM courses ORDER BY code", String.class));
        m.addAttribute("skills", db.queryForList("SELECT id,name FROM skills ORDER BY name"));
        m.addAttribute("types", List.of("Course", "Hackathon")); m.addAttribute("fType", type); m.addAttribute("fCourse", course); m.addAttribute("fSkill", skill);
        return "requests";
    }
    @GetMapping("/post")
    String postForm(HttpSession s, Model m) {
        Integer u = uid(s); if (u == null) return "redirect:/login";
        m.addAttribute("courses", db.queryForList("SELECT code FROM courses ORDER BY (code IN (SELECT course_code FROM user_course WHERE user_id=?)) DESC, code", String.class, u));
        m.addAttribute("skills", db.queryForList("SELECT id,name FROM skills ORDER BY name"));
        return "post";
    }
    @PostMapping("/post")
    String post(@RequestParam String title, @RequestParam String type, @RequestParam(defaultValue = "") String course, @RequestParam int need,
                @RequestParam(defaultValue = "") String description, @RequestParam(required = false) List<Integer> skill,
                @RequestParam(defaultValue = "") String skillsText, @RequestParam(defaultValue = "0") int occ, HttpSession s) {
        Integer u = uid(s); if (u == null) return "redirect:/login";
        String cc = null;
        if (type.equals("Course")) {
            cc = cleanCourse(course);
            if (cc == null) return "redirect:/post?msg=badcourse";
            db.update("INSERT IGNORE INTO courses(code) VALUES(?)", cc);
        }
        final String courseCode = cc;
        GeneratedKeyHolder kh = new GeneratedKeyHolder();
        db.update(c -> {
            PreparedStatement p = c.prepareStatement("INSERT INTO team_request(poster_id,title,type,course_code,need,description,skills_text,occ_no) VALUES(?,?,?,?,?,?,?,?)", Statement.RETURN_GENERATED_KEYS);
            p.setInt(1, u); p.setString(2, title.trim()); p.setString(3, type);
            p.setString(4, courseCode);
            p.setInt(5, Math.max(1, need)); p.setString(6, description.trim());
            p.setString(7, type.equals("Course") && !skillsText.trim().isEmpty() ? skillsText.trim() : null);
            if (type.equals("Course") && occ > 0) p.setInt(8, occ); else p.setNull(8, java.sql.Types.INTEGER);
            return p;
        }, kh);
        int id = kh.getKey().intValue();
        if (type.equals("Hackathon") && skill != null) for (int k : skill) db.update("INSERT INTO request_skill VALUES(?,?)", id, k);
        return "redirect:/my";
    }

    // ---------- applications ----------
    @PostMapping("/apply/{id}")
    String apply(@PathVariable int id, HttpSession s) {
        Integer u = uid(s); if (u == null) return "redirect:/login";
        List<Map<String, Object>> r = db.queryForList("SELECT poster_id,title,need,(SELECT COUNT(*) FROM application a WHERE a.request_id=team_request.id AND a.status='APPROVED') approved FROM team_request WHERE id=? AND status='OPEN'", id);
        if (r.isEmpty()) return "redirect:/requests";
        Map<String, Object> q = r.get(0);
        if (((Number) q.get("poster_id")).intValue() == u) return "redirect:/requests?msg=own";
        if (((Number) q.get("approved")).intValue() >= ((Number) q.get("need")).intValue()) return "redirect:/requests?msg=full";
        if (db.update("INSERT IGNORE INTO application(request_id,applicant_id) VALUES(?,?)", id, u) > 0) {
            String me = db.queryForObject("SELECT name FROM users WHERE id=?", String.class, u);
            notifyUser(((Number) q.get("poster_id")).intValue(), me + " applied to \"" + q.get("title") + "\".");
        }
        return "redirect:/requests";
    }
    // the owner can delete their own post; applicants are notified
    @PostMapping("/request/{id}/delete")
    String deleteOwn(@PathVariable int id, HttpSession s) {
        Integer u = uid(s); if (u == null) return "redirect:/login";
        List<Map<String, Object>> r = db.queryForList("SELECT title FROM team_request WHERE id=? AND poster_id=?", id, u);
        if (!r.isEmpty()) {
            for (Integer a : db.queryForList("SELECT applicant_id FROM application WHERE request_id=?", Integer.class, id))
                notifyUser(a, "The request \"" + r.get(0).get("title") + "\" was deleted by its owner.");
            db.update("DELETE FROM team_request WHERE id=? AND poster_id=?", id, u);
        }
        return "redirect:/my?msg=deleted";
    }
    @PostMapping("/withdraw/{id}")
    String withdraw(@PathVariable int id, HttpSession s) {
        Integer u = uid(s); if (u == null) return "redirect:/login";
        db.update("DELETE FROM application WHERE request_id=? AND applicant_id=? AND status='PENDING'", id, u);
        return "redirect:/requests";
    }
    @GetMapping("/my")
    String my(HttpSession s, Model m) {
        Integer u = uid(s); if (u == null) return "redirect:/login";
        List<Map<String, Object>> mine = db.queryForList("SELECT id,title,type,course_code,need,(SELECT COUNT(*) FROM application c WHERE c.request_id=team_request.id AND c.status='APPROVED') approved FROM team_request WHERE poster_id=? ORDER BY created_at DESC", u);
        for (Map<String, Object> q : mine)
            q.put("apps", db.queryForList("SELECT a.id,a.status,u.name FROM application a JOIN users u ON u.id=a.applicant_id WHERE a.request_id=? ORDER BY a.created_at", q.get("id")));
        m.addAttribute("mine", mine);
        m.addAttribute("applied", db.queryForList("SELECT r.title,a.status FROM application a JOIN team_request r ON r.id=a.request_id WHERE a.applicant_id=? ORDER BY a.created_at DESC", u));
        return "my";
    }
    @PostMapping("/decide")
    String decide(@RequestParam int id, @RequestParam String status, HttpSession s) {
        Integer u = uid(s); if (u == null) return "redirect:/login";
        if (!status.equals("APPROVED") && !status.equals("REJECTED")) return "redirect:/my";
        // only the poster of the request may decide
        List<Map<String, Object>> r = db.queryForList("SELECT a.applicant_id,r.title FROM application a JOIN team_request r ON r.id=a.request_id WHERE a.id=? AND r.poster_id=? AND a.status='PENDING'", id, u);
        if (!r.isEmpty()) {
            if (status.equals("APPROVED")) {
                Map<String, Object> c = db.queryForMap("SELECT r.need,(SELECT COUNT(*) FROM application x WHERE x.request_id=r.id AND x.status='APPROVED') ap FROM application a JOIN team_request r ON r.id=a.request_id WHERE a.id=?", id);
                if (((Number) c.get("ap")).intValue() >= ((Number) c.get("need")).intValue()) return "redirect:/my?msg=full";
            }
            db.update("UPDATE application SET status=? WHERE id=?", status, id);
            notifyUser((Integer) r.get(0).get("applicant_id"), "Your application to \"" + r.get(0).get("title") + "\" was " + status.toLowerCase() + ".");
        }
        return "redirect:/my";
    }

    // ---------- recommendation ----------
    @GetMapping("/mates")
    String mates(HttpSession s, Model m) {
        Integer u = uid(s); if (u == null) return "redirect:/login";
        Set<String> mc = set(SQL_COURSES, u), ms = set(SQL_SKILLS, u), ml = set(SQL_SLOTS, u);
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> o : db.queryForList("SELECT id,name,degree FROM users WHERE id<>?", u)) {
            int id = (Integer) o.get("id"), score = 0; List<String> why = new ArrayList<>();
            Set<String> c = set(SQL_COURSES, id); c.retainAll(mc);
            Set<String> k = set(SQL_SKILLS, id); k.removeAll(ms);
            Set<String> l = set(SQL_SLOTS, id); l.retainAll(ml);
            if (!c.isEmpty()) { score += 3; why.add("same course: " + String.join(", ", c)); }
            if (!k.isEmpty()) { score += 2 * k.size(); why.add("adds skills: " + String.join(", ", k)); }
            if (!l.isEmpty()) { score += l.size(); why.add(l.size() + " shared free slot(s)"); }
            o.put("score", score); o.put("why", why.isEmpty() ? "No overlap yet" : String.join("; ", why)); out.add(o);
        }
        out.sort((a, b) -> (Integer) b.get("score") - (Integer) a.get("score"));
        m.addAttribute("list", out); return "mates";
    }

    // ---------- notifications ----------
    @GetMapping("/notifications")
    String notifications(HttpSession s, Model m) {
        Integer u = uid(s); if (u == null) return "redirect:/login";
        m.addAttribute("list", db.queryForList("SELECT message,is_read FROM notification WHERE user_id=? ORDER BY id DESC", u));
        db.update("UPDATE notification SET is_read=1 WHERE user_id=?", u);
        return "notifications";
    }

    // ---------- administrator ----------
    @GetMapping("/admin")
    String admin(HttpSession s, Model m) {
        if (!isAdmin(s)) return "redirect:/login";
        m.addAttribute("users", db.queryForList("SELECT id,name,email,role FROM users ORDER BY id"));
        m.addAttribute("reqs", db.queryForList("SELECT r.id,r.title,r.type,r.status,u.name poster FROM team_request r JOIN users u ON u.id=r.poster_id ORDER BY r.created_at DESC"));
        return "admin";
    }
    @PostMapping("/admin/request/{id}/delete")
    String deleteRequest(@PathVariable int id, HttpSession s) {
        if (isAdmin(s)) db.update("DELETE FROM team_request WHERE id=?", id);
        return "redirect:/admin";
    }
    @PostMapping("/admin/user/{id}/delete")
    String deleteUser(@PathVariable int id, HttpSession s) {
        // an administrator cannot delete their own account
        if (isAdmin(s) && id != uid(s)) db.update("DELETE FROM users WHERE id=? AND role<>'ADMIN'", id);
        return "redirect:/admin";
    }
}
