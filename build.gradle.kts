// Puts the convention plugins on the root project's classpath, so that every project loads the plugins they apply
// (Spotless, Spring Boot) from one class loader and shares their build services.
plugins {
    id("blog.java-conventions") apply false
}
