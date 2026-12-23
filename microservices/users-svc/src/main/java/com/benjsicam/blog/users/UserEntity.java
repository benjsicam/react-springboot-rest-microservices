package com.benjsicam.blog.users;

import com.benjsicam.blog.data.jpa.RecordEntity;
import com.benjsicam.blog.data.query.EntityFields;
import com.benjsicam.blog.data.query.FieldType;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

/** A user's account. The email is unique: one account per email. */
@Entity
@Table(name = "users")
public class UserEntity extends RecordEntity {

    /** The fields that queries may filter, sort and select on. */
    public static final EntityFields FIELDS =
            EntityFields.builder()
                    .field("name", FieldType.STRING)
                    .field("email", FieldType.STRING)
                    .field("password", FieldType.STRING)
                    .field("age", FieldType.INT)
                    .field("createdAt", FieldType.DATE_TIME)
                    .field("updatedAt", FieldType.DATE_TIME)
                    .field("version", FieldType.INT)
                    .build();

    private String name;

    private String email;

    /** The bcrypt hash of the password, which the gateway makes and checks. */
    private String password;

    private Integer age;

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getEmail() {
        return email;
    }

    public void setEmail(String email) {
        this.email = email;
    }

    public String getPassword() {
        return password;
    }

    public void setPassword(String password) {
        this.password = password;
    }

    public Integer getAge() {
        return age;
    }

    public void setAge(Integer age) {
        this.age = age;
    }
}
