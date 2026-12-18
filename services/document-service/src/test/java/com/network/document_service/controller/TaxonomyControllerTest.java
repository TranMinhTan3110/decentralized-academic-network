package com.network.document_service.controller;

import com.network.document_service.entity.Course;
import com.network.document_service.entity.Faculty;
import com.network.document_service.entity.University;
import com.network.document_service.service.TaxonomyService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(TaxonomyController.class)
class TaxonomyControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockBean
    private TaxonomyService taxonomyService;

    @Test
    void getAllUniversities_shouldReturn200() throws Exception {
        when(taxonomyService.getAllUniversities()).thenReturn(List.of(
                University.builder().name("NEU").build()
        ));

        mockMvc.perform(get("/api/universities").accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data[0].name").value("NEU"));
    }

    @Test
    void getUniversityById_shouldReturn200() throws Exception {
        UUID id = UUID.randomUUID();
        when(taxonomyService.getUniversityById(id)).thenReturn(
                University.builder().id(id).name("HUST").build()
        );

        mockMvc.perform(get("/api/universities/" + id).accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.name").value("HUST"));
    }

    @Test
    void getFaculties_shouldReturn200() throws Exception {
        UUID id = UUID.randomUUID();
        when(taxonomyService.getFacultiesByUniversity(id)).thenReturn(List.of(
                Faculty.builder().name("Khoa CNTT").build()
        ));

        mockMvc.perform(get("/api/universities/" + id + "/faculties").accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].name").value("Khoa CNTT"));
    }

    @Test
    void getCourses_shouldReturn200() throws Exception {
        when(taxonomyService.getCourses(null, null)).thenReturn(List.of(
                Course.builder().name("Java OOP").build()
        ));

        mockMvc.perform(get("/api/courses").accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].name").value("Java OOP"));
    }

    @Test
    void getCourseDetail_v1_shouldReturn200() throws Exception {
        UUID id = UUID.randomUUID();
        when(taxonomyService.getCourseDetail(id)).thenReturn(
                com.network.document_service.dto.response.CourseDetailResponse.builder()
                        .id(id)
                        .name("Toán rời rạc")
                        .code("MATH101")
                        .documentCount(3)
                        .build()
        );

        mockMvc.perform(get("/api/v1/courses/" + id).accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.code").value("MATH101"))
                .andExpect(jsonPath("$.data.documentCount").value(3));
    }

    @Test
    void getAllUniversities_v1_shouldReturn200() throws Exception {
        when(taxonomyService.getAllUniversities()).thenReturn(List.of(
                University.builder().name("NEU").build()
        ));

        mockMvc.perform(get("/api/v1/universities").accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true));
    }

    @Test
    void getAreas_shouldReturn200() throws Exception {
        when(taxonomyService.getAreas()).thenReturn(List.of("Công nghệ thông tin", "Kinh tế"));

        mockMvc.perform(get("/api/v1/taxonomy/areas").accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0]").value("Công nghệ thông tin"));
    }

    @Test
    void universityCrudEndpoints_shouldReturnExpectedStatus() throws Exception {
        UUID id = UUID.randomUUID();
        University uni = University.builder().id(id).code("HUST").name("Bách Khoa").build();
        when(taxonomyService.createUniversity("HUST", "Bách Khoa", "Hà Nội", null)).thenReturn(uni);
        when(taxonomyService.updateUniversity(eq(id), any(), any(), any(), any())).thenReturn(uni);
        doNothing().when(taxonomyService).deleteUniversity(id);

        mockMvc.perform(post("/api/universities")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"HUST\",\"name\":\"Bách Khoa\",\"city\":\"Hà Nội\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.code").value("HUST"));

        mockMvc.perform(put("/api/universities/" + id)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"HUST\",\"name\":\"Bách Khoa\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.code").value("HUST"));

        mockMvc.perform(delete("/api/universities/" + id))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true));
    }

    @Test
    void facultyCrudEndpoints_shouldReturnExpectedStatus() throws Exception {
        UUID id = UUID.randomUUID();
        Faculty faculty = Faculty.builder().id(id).code("IT").name("CNTT").build();
        when(taxonomyService.getAllFaculties()).thenReturn(List.of(faculty));
        when(taxonomyService.createFaculty("IT", "CNTT", "Desc")).thenReturn(faculty);
        when(taxonomyService.updateFaculty(eq(id), any(), any(), any())).thenReturn(faculty);
        doNothing().when(taxonomyService).deleteFaculty(id);

        mockMvc.perform(get("/api/faculties").accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].code").value("IT"));

        mockMvc.perform(post("/api/faculties")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"IT\",\"name\":\"CNTT\",\"description\":\"Desc\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.code").value("IT"));

        mockMvc.perform(put("/api/faculties/" + id)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"IT\",\"name\":\"CNTT\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.code").value("IT"));

        mockMvc.perform(delete("/api/faculties/" + id))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true));
    }

    @Test
    void courseCrudEndpoints_shouldReturnExpectedStatus() throws Exception {
        UUID id = UUID.randomUUID();
        Course course = Course.builder().id(id).code("CS101").name("Intro CS").build();
        when(taxonomyService.createCourse("CS101", "Intro CS", "IT", "Desc")).thenReturn(course);
        when(taxonomyService.updateCourse(eq(id), any(), any(), any(), any())).thenReturn(course);
        doNothing().when(taxonomyService).deleteCourse(id);

        mockMvc.perform(post("/api/courses")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"CS101\",\"name\":\"Intro CS\",\"area\":\"IT\",\"description\":\"Desc\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.code").value("CS101"));

        mockMvc.perform(put("/api/courses/" + id)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"CS101\",\"name\":\"Intro CS\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.code").value("CS101"));

        mockMvc.perform(delete("/api/courses/" + id))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true));
    }
}
