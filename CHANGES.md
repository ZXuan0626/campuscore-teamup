# Changes on 22 December 2026

The 47 test cases of Weekly Progress 9 were run once with a script. Nine failed and were corrected.

| Defect | Test case | Correction | File |
|---|---|---|---|
| D01 | TC01 | Confirmation after registration | TeamUpApplication.java, profile.html |
| D02 | TC07 | Administrator login opens the administration page | TeamUpApplication.java |
| D03 | TC14 | Server checks title, members needed and lengths | TeamUpApplication.java, post.html |
| D04 | TC19 | Correct message when deleting another student's post | TeamUpApplication.java, my.html |
| D05 | TC22 | Reason shown when the post is no longer open | TeamUpApplication.java, requests.html |
| D06 | TC42 | Date and time on notifications | TeamUpApplication.java, notifications.html |
| D07, D08 | TC44, TC45 | Confirmation after removing a post or user | TeamUpApplication.java, admin.html |
| D09 | TC47 | "Are you sure" step before removal | admin.html |

Also changed:
- Very long names and titles no longer cause an error page.
- A removed user is logged out instead of seeing an error page.
- The administrator is no longer recommended as a teammate.
- Messages after applying ("Application sent", "already applied").
- `application.properties`: removed a space after the password, which made MySQL logins fail.
- `pom.xml`: Java version 21 changed to 17, so JDK 17 works as the README says.
- `style.css`: small spacing and phone layout rules at the end.
- `demo-data.sql`: sample data.

The code was tested with Spring MVC 4.3 and MariaDB 10.11, not with Spring Boot 3.2 and MySQL 8. Run it once with `mvn spring-boot:run` before merging to `main`.
