package com.network.document_service.service;

import com.network.document_service.entity.Course;
import com.network.document_service.entity.Document;
import com.network.document_service.entity.Faculty;
import com.network.document_service.entity.University;
import com.network.document_service.exception.BadRequestException;
import com.network.document_service.exception.ResourceNotFoundException;
import com.network.document_service.repository.CourseRepository;
import com.network.document_service.repository.FacultyRepository;
import com.network.document_service.repository.UniversityRepository;
import com.network.document_service.service.impl.TaxonomyServiceImpl;
import org.junit.jupiter.api.Test;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class TaxonomyServiceTest {

    private final UniversityRepository universityRepo = mock(UniversityRepository.class);
    private final FacultyRepository facultyRepo = mock(FacultyRepository.class);
    private final CourseRepository courseRepo = mock(CourseRepository.class);
    private final com.network.document_service.repository.DocumentRepository documentRepo = mock(com.network.document_service.repository.DocumentRepository.class);

    private final TaxonomyService taxonomyService = new TaxonomyServiceImpl(universityRepo, facultyRepo, courseRepo, documentRepo);

    @Test
    void getCourseDetail_shouldReturnDetailWithCount() {
        UUID courseId = UUID.randomUUID();
        when(courseRepo.findById(courseId)).thenReturn(Optional.of(Course.builder().id(courseId).name("CS101").code("CS101").build()));
        when(documentRepo.countByCourseId(courseId)).thenReturn(7);
        when(documentRepo.findByCourseIdOrderByCreatedAtDesc(eq(courseId), any())).thenReturn(List.of());

        var detail = taxonomyService.getCourseDetail(courseId);
        assertNotNull(detail);
        assertEquals("CS101", detail.getName());
        assertEquals(7, detail.getDocumentCount());
    }

    @Test
    void getAllUniversities_shouldReturnList() {
        when(universityRepo.findAll()).thenReturn(List.of(University.builder().name("ĐH Bách Khoa").build()));

        var result = taxonomyService.getAllUniversities();
        assertEquals(1, result.size());
        assertEquals("ĐH Bách Khoa", result.get(0).getName());
    }

    @Test
    void getUniversityById_found_shouldReturn() {
        UUID id = UUID.randomUUID();
        when(universityRepo.findById(id)).thenReturn(Optional.of(University.builder().id(id).name("NEU").build()));

        University uni = taxonomyService.getUniversityById(id);
        assertNotNull(uni);
        assertEquals("NEU", uni.getName());
    }

    @Test
    void getUniversityById_notFound_shouldThrow() {
        UUID id = UUID.randomUUID();
        when(universityRepo.findById(id)).thenReturn(Optional.empty());

        assertThrows(ResourceNotFoundException.class, () -> taxonomyService.getUniversityById(id));
    }

    @Test
    void getFacultiesByUniversity_shouldReturnList() {
        UUID uniId = UUID.randomUUID();
        when(facultyRepo.findByUniversityId(uniId)).thenReturn(List.of(Faculty.builder().name("CNTT").build()));

        var list = taxonomyService.getFacultiesByUniversity(uniId);
        assertEquals(1, list.size());
    }

    @Test
    void getCourses_withFacultyId_shouldFilterByFaculty() {
        UUID fId = UUID.randomUUID();
        when(courseRepo.findByFacultyId(fId)).thenReturn(List.of(Course.builder().name("Java").build()));

        var list = taxonomyService.getCourses(null, fId);
        assertEquals(1, list.size());
    }

    @Test
    void getCourses_withArea_shouldFilterByArea() {
        when(courseRepo.findByAreaIgnoreCase("Toan")).thenReturn(List.of(Course.builder().name("Giai tich").build()));

        var list = taxonomyService.getCourses("Toan", null);
        assertEquals(1, list.size());
    }

    @Test
    void getCourses_withoutFilter_shouldReturnAll() {
        when(courseRepo.findAll()).thenReturn(List.of(Course.builder().name("General").build()));

        var list = taxonomyService.getCourses(null, null);
        assertEquals(1, list.size());
    }

    @Test
    void getAreas_shouldReturnDistinctAreas() {
        when(courseRepo.findDistinctAreas()).thenReturn(List.of("IT", "Finance"));

        var list = taxonomyService.getAreas();
        assertEquals(2, list.size());
        assertEquals("IT", list.get(0));
    }

    @Test
    void createUniversity_valid_shouldSave() {
        when(universityRepo.findByCodeIgnoreCase("HUST")).thenReturn(Optional.empty());
        when(universityRepo.save(any(University.class))).thenAnswer(inv -> inv.getArgument(0));

        University uni = taxonomyService.createUniversity(" hust ", " ĐH Bách Khoa ", " TP.HCM ", " Mô tả ");
        assertEquals("HUST", uni.getCode());
        assertEquals("ĐH Bách Khoa", uni.getName());
        assertEquals("TP.HCM", uni.getCity());
        assertEquals("Mô tả", uni.getDescription());
        assertEquals(0, uni.getTotalDocumentsCount());
    }

    @Test
    void createUniversity_defaultCityAndNullDesc_shouldSave() {
        when(universityRepo.findByCodeIgnoreCase("NEU")).thenReturn(Optional.empty());
        when(universityRepo.save(any(University.class))).thenAnswer(inv -> inv.getArgument(0));

        University uni = taxonomyService.createUniversity("NEU", "KTQD", "   ", null);
        assertEquals("Hà Nội", uni.getCity());
        assertNull(uni.getDescription());

        University uni2 = taxonomyService.createUniversity("UET", "Công nghệ", null, null);
        assertEquals("Hà Nội", uni2.getCity());
    }

    @Test
    void createUniversity_blankCodeOrName_shouldThrow() {
        assertThrows(BadRequestException.class, () -> taxonomyService.createUniversity(null, "Name", null, null));
        assertThrows(BadRequestException.class, () -> taxonomyService.createUniversity("CODE", "  ", null, null));
        assertThrows(BadRequestException.class, () -> taxonomyService.createUniversity("  ", "Name", null, null));
        assertThrows(BadRequestException.class, () -> taxonomyService.createUniversity("CODE", null, null, null));
    }

    @Test
    void createUniversity_duplicateCode_shouldThrow() {
        when(universityRepo.findByCodeIgnoreCase("HUST")).thenReturn(Optional.of(University.builder().code("HUST").build()));
        assertThrows(BadRequestException.class, () -> taxonomyService.createUniversity("hust", "Bách Khoa", null, null));
    }

    @Test
    void updateUniversity_validAndSameCode_shouldUpdate() {
        UUID id = UUID.randomUUID();
        University existing = University.builder().id(id).code("HUST").name("Old").city("OldCity").build();
        when(universityRepo.findById(id)).thenReturn(Optional.of(existing));
        when(universityRepo.findByCodeIgnoreCase("HUST")).thenReturn(Optional.of(existing));
        when(universityRepo.save(any(University.class))).thenAnswer(inv -> inv.getArgument(0));

        University updated = taxonomyService.updateUniversity(id, "hust", "New Name", "HCM", "Desc");
        assertEquals("HUST", updated.getCode());
        assertEquals("New Name", updated.getName());
        assertEquals("HCM", updated.getCity());
        assertEquals("Desc", updated.getDescription());
    }

    @Test
    void updateUniversity_nullAndBlankFields_shouldKeepExisting() {
        UUID id = UUID.randomUUID();
        University existing = University.builder().id(id).code("HUST").name("Old").city("OldCity").description("OldDesc").build();
        when(universityRepo.findById(id)).thenReturn(Optional.of(existing));
        when(universityRepo.save(any(University.class))).thenAnswer(inv -> inv.getArgument(0));

        University updated = taxonomyService.updateUniversity(id, " ", null, " ", null);
        assertEquals("HUST", updated.getCode());
        assertEquals("Old", updated.getName());
        assertEquals("OldCity", updated.getCity());
        assertEquals("OldDesc", updated.getDescription());

        University updated2 = taxonomyService.updateUniversity(id, null, " ", null, " ");
        assertEquals("", updated2.getDescription());
    }

    @Test
    void updateUniversity_duplicateCodeOnOther_shouldThrow() {
        UUID id = UUID.randomUUID();
        UUID otherId = UUID.randomUUID();
        when(universityRepo.findById(id)).thenReturn(Optional.of(University.builder().id(id).code("HUST").build()));
        when(universityRepo.findByCodeIgnoreCase("NEU")).thenReturn(Optional.of(University.builder().id(otherId).code("NEU").build()));

        assertThrows(BadRequestException.class, () -> taxonomyService.updateUniversity(id, "NEU", null, null, null));
    }

    @Test
    void deleteUniversity_shouldDelete() {
        UUID id = UUID.randomUUID();
        University existing = University.builder().id(id).build();
        when(universityRepo.findById(id)).thenReturn(Optional.of(existing));

        taxonomyService.deleteUniversity(id);
        verify(universityRepo).delete(existing);
    }

    @Test
    void getAllFaculties_shouldReturnList() {
        when(facultyRepo.findAll()).thenReturn(List.of(Faculty.builder().name("CNTT").build()));
        assertEquals(1, taxonomyService.getAllFaculties().size());
    }

    @Test
    void getFacultiesByUniversity_empty_shouldFallbackToAll() {
        UUID uniId = UUID.randomUUID();
        when(facultyRepo.findByUniversityId(uniId)).thenReturn(List.of());
        when(facultyRepo.findAll()).thenReturn(List.of(Faculty.builder().name("All").build()));
        assertEquals(1, taxonomyService.getFacultiesByUniversity(uniId).size());

        when(facultyRepo.findByUniversityId(uniId)).thenReturn(null);
        assertEquals(1, taxonomyService.getFacultiesByUniversity(uniId).size());
    }

    @Test
    void createFaculty_validAndInvalid_shouldWork() {
        when(facultyRepo.findByCodeIgnoreCase("IT")).thenReturn(Optional.empty());
        when(facultyRepo.save(any(Faculty.class))).thenAnswer(inv -> inv.getArgument(0));

        Faculty f = taxonomyService.createFaculty(" it ", " CNTT ", " Desc ");
        assertEquals("IT", f.getCode());
        assertEquals("CNTT", f.getName());
        assertEquals("Desc", f.getDescription());

        Faculty f2 = taxonomyService.createFaculty("CS", "KHMT", null);
        assertNull(f2.getDescription());

        assertThrows(BadRequestException.class, () -> taxonomyService.createFaculty(null, "Name", null));
        assertThrows(BadRequestException.class, () -> taxonomyService.createFaculty("IT", " ", null));
        assertThrows(BadRequestException.class, () -> taxonomyService.createFaculty(" ", "Name", null));
        assertThrows(BadRequestException.class, () -> taxonomyService.createFaculty("IT", null, null));

        when(facultyRepo.findByCodeIgnoreCase("IT")).thenReturn(Optional.of(f));
        assertThrows(BadRequestException.class, () -> taxonomyService.createFaculty("it", "CNTT", null));
    }

    @Test
    void updateFaculty_validAndErrors_shouldWork() {
        UUID id = UUID.randomUUID();
        UUID otherId = UUID.randomUUID();
        Faculty existing = Faculty.builder().id(id).code("IT").name("Old").build();
        when(facultyRepo.findById(id)).thenReturn(Optional.of(existing));
        when(facultyRepo.findByCodeIgnoreCase("IT")).thenReturn(Optional.of(existing));
        when(facultyRepo.save(any(Faculty.class))).thenAnswer(inv -> inv.getArgument(0));

        Faculty updated = taxonomyService.updateFaculty(id, "it", "New", "Desc");
        assertEquals("IT", updated.getCode());
        assertEquals("New", updated.getName());
        assertEquals("Desc", updated.getDescription());

        Faculty updatedBlank = taxonomyService.updateFaculty(id, " ", " ", null);
        assertEquals("New", updatedBlank.getName());

        Faculty updatedNull = taxonomyService.updateFaculty(id, null, null, null);
        assertEquals("New", updatedNull.getName());

        when(facultyRepo.findByCodeIgnoreCase("EE")).thenReturn(Optional.of(Faculty.builder().id(otherId).code("EE").build()));
        assertThrows(BadRequestException.class, () -> taxonomyService.updateFaculty(id, "EE", null, null));

        UUID missingId = UUID.randomUUID();
        when(facultyRepo.findById(missingId)).thenReturn(Optional.empty());
        assertThrows(ResourceNotFoundException.class, () -> taxonomyService.updateFaculty(missingId, "X", "Y", null));
    }

    @Test
    void deleteFaculty_foundAndNotFound_shouldWork() {
        UUID id = UUID.randomUUID();
        Faculty existing = Faculty.builder().id(id).build();
        when(facultyRepo.findById(id)).thenReturn(Optional.of(existing));
        taxonomyService.deleteFaculty(id);
        verify(facultyRepo).delete(existing);

        UUID missingId = UUID.randomUUID();
        when(facultyRepo.findById(missingId)).thenReturn(Optional.empty());
        assertThrows(ResourceNotFoundException.class, () -> taxonomyService.deleteFaculty(missingId));
    }

    @Test
    void getCourses_blankArea_shouldReturnAll() {
        when(courseRepo.findAll()).thenReturn(List.of(Course.builder().name("All").build()));
        assertEquals(1, taxonomyService.getCourses("  ", null).size());
    }

    @Test
    void createCourse_validAndInvalid_shouldWork() {
        when(courseRepo.findByCodeIgnoreCase("CS101")).thenReturn(Optional.empty());
        when(courseRepo.save(any(Course.class))).thenAnswer(inv -> inv.getArgument(0));

        Course c = taxonomyService.createCourse(" cs101 ", " Intro CS ", " CNTT ", " Desc ");
        assertEquals("CS101", c.getCode());
        assertEquals("Intro CS", c.getName());
        assertEquals("CNTT", c.getArea());
        assertEquals("Desc", c.getDescription());

        Course c2 = taxonomyService.createCourse("CS102", "Algo", " ", null);
        assertEquals("Đại cương", c2.getArea());
        assertNull(c2.getDescription());

        Course c3 = taxonomyService.createCourse("CS103", "OS", null, null);
        assertEquals("Đại cương", c3.getArea());

        assertThrows(BadRequestException.class, () -> taxonomyService.createCourse(null, "Name", null, null));
        assertThrows(BadRequestException.class, () -> taxonomyService.createCourse("CS", " ", null, null));
        assertThrows(BadRequestException.class, () -> taxonomyService.createCourse(" ", "Name", null, null));
        assertThrows(BadRequestException.class, () -> taxonomyService.createCourse("CS", null, null, null));

        when(courseRepo.findByCodeIgnoreCase("CS101")).thenReturn(Optional.of(c));
        assertThrows(BadRequestException.class, () -> taxonomyService.createCourse("cs101", "Intro", null, null));
    }

    @Test
    void updateCourse_validAndErrors_shouldWork() {
        UUID id = UUID.randomUUID();
        UUID otherId = UUID.randomUUID();
        Course existing = Course.builder().id(id).code("CS101").name("Old").area("OldArea").build();
        when(courseRepo.findById(id)).thenReturn(Optional.of(existing));
        when(courseRepo.findByCodeIgnoreCase("CS101")).thenReturn(Optional.of(existing));
        when(courseRepo.save(any(Course.class))).thenAnswer(inv -> inv.getArgument(0));

        Course updated = taxonomyService.updateCourse(id, "cs101", "New", "NewArea", "Desc");
        assertEquals("CS101", updated.getCode());
        assertEquals("New", updated.getName());
        assertEquals("NewArea", updated.getArea());
        assertEquals("Desc", updated.getDescription());

        Course updatedBlank = taxonomyService.updateCourse(id, " ", " ", " ", null);
        assertEquals("New", updatedBlank.getName());

        Course updatedNull = taxonomyService.updateCourse(id, null, null, null, null);
        assertEquals("New", updatedNull.getName());

        when(courseRepo.findByCodeIgnoreCase("CS999")).thenReturn(Optional.of(Course.builder().id(otherId).code("CS999").build()));
        assertThrows(BadRequestException.class, () -> taxonomyService.updateCourse(id, "CS999", null, null, null));

        UUID missingId = UUID.randomUUID();
        when(courseRepo.findById(missingId)).thenReturn(Optional.empty());
        assertThrows(ResourceNotFoundException.class, () -> taxonomyService.updateCourse(missingId, "X", "Y", null, null));
    }

    @Test
    void deleteCourse_foundAndNotFound_shouldWork() {
        UUID id = UUID.randomUUID();
        Course existing = Course.builder().id(id).build();
        when(courseRepo.findById(id)).thenReturn(Optional.of(existing));
        taxonomyService.deleteCourse(id);
        verify(courseRepo).delete(existing);

        UUID missingId = UUID.randomUUID();
        when(courseRepo.findById(missingId)).thenReturn(Optional.empty());
        assertThrows(ResourceNotFoundException.class, () -> taxonomyService.deleteCourse(missingId));
    }

    @Test
    void getCourseDetail_withDocumentsAndNullDocumentsAndNotFound_shouldWork() {
        UUID courseId = UUID.randomUUID();
        Course course = Course.builder().id(courseId).name("CS101").code("CS101").area("IT").build();
        when(courseRepo.findById(courseId)).thenReturn(Optional.of(course));
        when(documentRepo.countByCourseId(courseId)).thenReturn(2);

        Document docWithUni = Document.builder()
                .id(UUID.randomUUID())
                .title("Doc 1")
                .university(University.builder().name("HUST").build())
                .createdAt(OffsetDateTime.now())
                .build();
        Document docWithoutUni = Document.builder()
                .id(UUID.randomUUID())
                .title("Doc 2")
                .university(null)
                .createdAt(OffsetDateTime.now())
                .build();
        when(documentRepo.findByCourseIdOrderByCreatedAtDesc(eq(courseId), any()))
                .thenReturn(List.of(docWithUni, docWithoutUni));

        var detail = taxonomyService.getCourseDetail(courseId);
        assertEquals(2, detail.getRecentDocuments().size());
        assertEquals("HUST", detail.getRecentDocuments().get(0).getUniversityName());
        assertNull(detail.getRecentDocuments().get(1).getUniversityName());

        when(documentRepo.findByCourseIdOrderByCreatedAtDesc(eq(courseId), any())).thenReturn(null);
        var detailNull = taxonomyService.getCourseDetail(courseId);
        assertTrue(detailNull.getRecentDocuments().isEmpty());

        UUID missingId = UUID.randomUUID();
        when(courseRepo.findById(missingId)).thenReturn(Optional.empty());
        assertThrows(ResourceNotFoundException.class, () -> taxonomyService.getCourseDetail(missingId));
    }
}
