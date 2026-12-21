package com.example.app.controller;

import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;

@Controller
public class PageContoller {

    // Clean pretty routes
    @GetMapping("/login")
    public String login() {
        return "forward:/loggin/loggin.html";
    }

    @GetMapping("/register")
    public String register() {
        return "forward:/register/register.html";
    }

    @GetMapping("/dashboard")
    public String dashboard() {
        return "forward:/dashboard/dashboard.html";
    }

    @GetMapping("/waiting-room")
    public String waitingRoom() {
        return "forward:/waiting_room/waiting_room.html";
    }

    @GetMapping("/create")
    public String createPost() {
        return "forward:/create/create-post.html";
    }

    // Dynamic Tag Community: keeps /t/{tag} in URL bar!
    @GetMapping("/t/{tag}")
    public String tagCommunity(@PathVariable String tag) {
        return "forward:/tag.html";
    }

    // Shareable Single Post: keeps /posts/{id} in URL bar!
    @GetMapping("/posts/{id}")
    public String singlePost(@PathVariable Long id) {
        return "forward:/post.html";
    }

    @GetMapping({"/about-us", "/about"})
    public String aboutUs() {
        return "forward:/about.html";
    }

//    @GetMapping("/error")
//    public String handleError() {
//        return "forward:/error/error.html";
//    }

    @GetMapping("/search")
    public String searchPage() {
        return "forward:/search.html";
    }

    @GetMapping("/admin")
    public String adminWorkspace() {
        return "forward:/admin/admin.html";
    }

}