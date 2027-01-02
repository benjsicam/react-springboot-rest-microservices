// A library that the services share: an ordinary jar, with Spring Boot's dependency versions.
plugins {
    id("blog.java-conventions")
    `java-library`
}

// blog-proto, blog-platform and blog-data: a name of its own in the applications' lib folders
base {
    archivesName = "blog-${project.name}"
}
