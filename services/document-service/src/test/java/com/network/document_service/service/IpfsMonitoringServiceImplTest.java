package com.network.document_service.service;

import com.network.document_service.client.impl.LocalKuboIpfsClient;
import com.network.document_service.client.impl.PinataIpfsClient;
import com.network.document_service.config.IpfsProperties;
import com.network.document_service.dto.response.ipfs.*;
import com.network.document_service.entity.Document;
import com.network.document_service.exception.BadRequestException;
import com.network.document_service.exception.ResourceNotFoundException;
import com.network.document_service.repository.DocumentRepository;
import com.network.document_service.service.impl.IpfsMonitoringServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class IpfsMonitoringServiceImplTest {

    @Mock
    private LocalKuboIpfsClient localKuboClient;

    @Mock
    private PinataIpfsClient pinataClient;

    @Mock
    private DocumentRepository documentRepository;

    @Mock
    private IpfsProperties ipfsProperties;

    @InjectMocks
    private IpfsMonitoringServiceImpl ipfsMonitoringService;

    @BeforeEach
    void setUp() {
        IpfsProperties.Local local = new IpfsProperties.Local();
        local.setGatewayUrl("http://localhost:8080/ipfs/");
        IpfsProperties.Pinata pinata = new IpfsProperties.Pinata();
        pinata.setGatewayUrl("https://gateway.pinata.cloud/ipfs/");

        lenient().when(ipfsProperties.getLocal()).thenReturn(local);
        lenient().when(ipfsProperties.getPinata()).thenReturn(pinata);
    }

    @Test
    void getOverview_whenBothOnline_returnsHealthy() {
        when(documentRepository.count()).thenReturn(50L);
        when(documentRepository.countByIsPinnedLocalTrueAndIsPinnedRemoteTrue()).thenReturn(45L);
        when(documentRepository.countByIsPinnedLocalTrueAndIsPinnedRemoteFalse()).thenReturn(3L);
        when(documentRepository.countByIsPinnedLocalFalseAndIsPinnedRemoteTrue()).thenReturn(2L);
        when(documentRepository.countByIsPinnedLocalFalseAndIsPinnedRemoteFalse()).thenReturn(0L);

        when(localKuboClient.getKuboHealth()).thenReturn(KuboHealthDto.builder().online(true).pingMs(10L).build());
        when(pinataClient.getPinataHealth()).thenReturn(PinataHealthDto.builder().online(true).pingMs(40L).build());

        IpfsClusterOverviewResponse overview = ipfsMonitoringService.getOverview();

        assertEquals("HEALTHY", overview.getStatus());
        assertEquals(50L, overview.getTotalDocuments());
        assertEquals(45L, overview.getPinnedBoth());
    }

    @Test
    void getTopology_whenDockerOffline_detectsDockerBottleneck() {
        when(localKuboClient.getKuboHealth()).thenReturn(KuboHealthDto.builder()
                .online(false)
                .errorMessage("Connection refused :5001")
                .build());
        when(pinataClient.getPinataHealth()).thenReturn(PinataHealthDto.builder()
                .online(true)
                .authenticated(true)
                .pingMs(45L)
                .totalPins(120L)
                .build());

        IpfsTopologyResponse topology = ipfsMonitoringService.getTopology();

        assertEquals("offline", topology.getKubo().getStatus());
        assertEquals("online", topology.getPinata().getStatus());
        assertEquals("DOCKER", topology.getVerdict().getFailingComponent());
        assertEquals("warning", topology.getVerdict().getLevel());
    }

    @Test
    void getTopology_whenPinataOffline_detectsPinataBottleneck() {
        when(localKuboClient.getKuboHealth()).thenReturn(KuboHealthDto.builder()
                .online(true)
                .pingMs(8L)
                .numObjects(120L)
                .build());
        when(pinataClient.getPinataHealth()).thenReturn(PinataHealthDto.builder()
                .online(false)
                .authenticated(false)
                .errorMessage("401 Unauthorized JWT expired")
                .build());

        IpfsTopologyResponse topology = ipfsMonitoringService.getTopology();

        assertEquals("online", topology.getKubo().getStatus());
        assertEquals("degraded", topology.getPinata().getStatus());
        assertEquals("PINATA", topology.getVerdict().getFailingComponent());
    }

    @Test
    void getTopology_whenBothOffline_detectsBothBottleneck() {
        when(localKuboClient.getKuboHealth()).thenReturn(KuboHealthDto.builder().online(false).build());
        when(pinataClient.getPinataHealth()).thenReturn(PinataHealthDto.builder().online(false).build());

        IpfsTopologyResponse topology = ipfsMonitoringService.getTopology();

        assertEquals("BOTH", topology.getVerdict().getFailingComponent());
        assertEquals("danger", topology.getVerdict().getLevel());
    }

    @Test
    void runDiagnostics_returnsHealthAssessment() {
        when(localKuboClient.getKuboHealth()).thenReturn(KuboHealthDto.builder().online(true).pingMs(12L).build());
        when(pinataClient.getPinataHealth()).thenReturn(PinataHealthDto.builder().online(true).pingMs(44L).build());

        IpfsDiagnosticResult result = ipfsMonitoringService.runDiagnostics();

        assertTrue(result.isHealthy());
        assertEquals("NONE", result.getBottleneckComponent());
    }

    @Test
    void syncDocumentToPinata_whenNotYetPinnedRemote_marksAsPinned() {
        UUID docId = UUID.randomUUID();
        Document doc = Document.builder()
                .id(docId)
                .title("Draft PDF")
                .ipfsCid("QmTest123")
                .isPinnedLocal(true)
                .isPinnedRemote(false)
                .build();

        when(documentRepository.findById(docId)).thenReturn(Optional.of(doc));

        ipfsMonitoringService.syncDocumentToPinata(docId);

        assertTrue(doc.getIsPinnedRemote());
        verify(documentRepository).save(doc);
    }

    @Test
    void getIpfsMode_returnsCurrentMode() {
        when(ipfsProperties.getMode()).thenReturn("hybrid");
        assertEquals("hybrid", ipfsMonitoringService.getIpfsMode());
    }

    @Test
    void updateIpfsMode_whenValid_updatesMode() {
        String updated = ipfsMonitoringService.updateIpfsMode("pinata-only");
        assertEquals("pinata-only", updated);
        verify(ipfsProperties).setMode("pinata-only");
    }

    @Test
    void updateIpfsMode_whenInvalid_throwsBadRequest() {
        assertThrows(com.network.document_service.exception.BadRequestException.class, () -> {
            ipfsMonitoringService.updateIpfsMode("invalid-mode");
        });
    }

    @Test
    void getConnectedPeers_delegatesToLocalKuboClient() {
        IpfsPeerDto peer = IpfsPeerDto.builder().peerId("12D3KooWPeer1").build();
        when(localKuboClient.getSwarmPeersDetail()).thenReturn(List.of(peer));

        List<IpfsPeerDto> peers = ipfsMonitoringService.getConnectedPeers();

        assertEquals(1, peers.size());
        assertEquals("12D3KooWPeer1", peers.get(0).getPeerId());
    }

    @Test
    void runGarbageCollection_delegatesToLocalKuboClient() {
        when(localKuboClient.runGarbageCollection()).thenReturn(Map.of("success", true, "clearedBlocks", 142L));

        Map<String, Object> result = ipfsMonitoringService.runGarbageCollection();

        assertTrue((Boolean) result.get("success"));
        assertEquals(142L, result.get("clearedBlocks"));
        verify(localKuboClient).runGarbageCollection();
    }

    @Test
    void getOverview_degradedAndCriticalStates() {
        when(localKuboClient.getKuboHealth()).thenReturn(KuboHealthDto.builder().online(true).build());
        when(pinataClient.getPinataHealth()).thenReturn(PinataHealthDto.builder().online(false).build());
        assertEquals("DEGRADED", ipfsMonitoringService.getOverview().getStatus());

        when(localKuboClient.getKuboHealth()).thenReturn(KuboHealthDto.builder().online(false).build());
        when(pinataClient.getPinataHealth()).thenReturn(PinataHealthDto.builder().online(true).build());
        assertEquals("DEGRADED", ipfsMonitoringService.getOverview().getStatus());

        when(pinataClient.getPinataHealth()).thenReturn(PinataHealthDto.builder().online(false).build());
        assertEquals("CRITICAL", ipfsMonitoringService.getOverview().getStatus());
    }

    @Test
    void getTopology_bothOnline_andPinataGenericOffline() {
        when(localKuboClient.getKuboHealth()).thenReturn(KuboHealthDto.builder().online(true).pingMs(5L).build());
        when(pinataClient.getPinataHealth()).thenReturn(PinataHealthDto.builder().online(true).pingMs(15L).build());

        IpfsTopologyResponse ok = ipfsMonitoringService.getTopology();
        assertEquals("success", ok.getVerdict().getLevel());
        assertEquals("NONE", ok.getVerdict().getFailingComponent());

        when(pinataClient.getPinataHealth()).thenReturn(PinataHealthDto.builder()
                .online(false).errorMessage("Connection timeout").build());
        IpfsTopologyResponse offline = ipfsMonitoringService.getTopology();
        assertEquals("offline", offline.getPinata().getStatus());
    }

    @Test
    void runDiagnostics_allFailureModes() {
        when(localKuboClient.getKuboHealth()).thenReturn(KuboHealthDto.builder().online(false).build());
        when(pinataClient.getPinataHealth()).thenReturn(PinataHealthDto.builder().online(false).build());
        assertEquals("BOTH", ipfsMonitoringService.runDiagnostics().getBottleneckComponent());

        when(localKuboClient.getKuboHealth()).thenReturn(KuboHealthDto.builder().online(false).build());
        when(pinataClient.getPinataHealth()).thenReturn(PinataHealthDto.builder().online(true).pingMs(10L).build());
        assertEquals("DOCKER", ipfsMonitoringService.runDiagnostics().getBottleneckComponent());

        when(localKuboClient.getKuboHealth()).thenReturn(KuboHealthDto.builder().online(true).pingMs(10L).build());
        when(pinataClient.getPinataHealth()).thenReturn(PinataHealthDto.builder().online(false).build());
        assertEquals("PINATA", ipfsMonitoringService.runDiagnostics().getBottleneckComponent());
    }

    @Test
    void getDesyncedDocuments_mapsPage() {
        Document doc = Document.builder().id(UUID.randomUUID()).title("Desync").ipfsCid("Qm1").isPinnedLocal(true).isPinnedRemote(false).build();
        when(documentRepository.findDesyncedDocuments(any())).thenReturn(new PageImpl<>(List.of(doc)));

        Page<DesyncedDocumentDto> page = ipfsMonitoringService.getDesyncedDocuments(PageRequest.of(0, 10));
        assertEquals(1, page.getTotalElements());
        assertEquals("Desync", page.getContent().get(0).getTitle());
    }

    @Test
    void syncDocumentToPinata_hybridAndErrorCases() {
        UUID missingId = UUID.randomUUID();
        when(documentRepository.findById(missingId)).thenReturn(Optional.empty());
        assertThrows(ResourceNotFoundException.class, () -> ipfsMonitoringService.syncDocumentToPinata(missingId));

        UUID alreadyId = UUID.randomUUID();
        Document alreadyDoc = Document.builder().id(alreadyId).isPinnedRemote(true).build();
        when(documentRepository.findById(alreadyId)).thenReturn(Optional.of(alreadyDoc));
        ipfsMonitoringService.syncDocumentToPinata(alreadyId);
        verify(documentRepository, never()).save(alreadyDoc);

        UUID hybridId = UUID.randomUUID();
        Document hybridDoc = Document.builder().id(hybridId).title("Hybrid Doc").ipfsCid("QmH").fileExtension("docx").isPinnedRemote(false).build();
        when(documentRepository.findById(hybridId)).thenReturn(Optional.of(hybridDoc));
        when(ipfsProperties.getMode()).thenReturn("hybrid");
        when(localKuboClient.getFileResource(eq("QmH"), anyString())).thenReturn(new ByteArrayResource("data".getBytes()));
        when(pinataClient.upload(any(), anyString())).thenReturn("QmPinata");

        ipfsMonitoringService.syncDocumentToPinata(hybridId);
        assertTrue(hybridDoc.getIsPinnedRemote());
        verify(documentRepository).save(hybridDoc);

        UUID failId = UUID.randomUUID();
        Document failDoc = Document.builder().id(failId).title("Fail Doc").ipfsCid("QmF").isPinnedRemote(false).build();
        when(documentRepository.findById(failId)).thenReturn(Optional.of(failDoc));
        when(localKuboClient.getFileResource(eq("QmF"), anyString())).thenThrow(new RuntimeException("Kubo down"));
        assertThrows(RuntimeException.class, () -> ipfsMonitoringService.syncDocumentToPinata(failId));
    }

    @Test
    void syncAllDesyncedToPinata_handlesMockAndHybridSuccessAndFailure() {
        Document d1 = Document.builder().id(UUID.randomUUID()).title("Doc 1").ipfsCid("Qm1").isPinnedRemote(false).build();
        Document d2 = Document.builder().id(UUID.randomUUID()).title("Doc 2").ipfsCid("Qm2").fileExtension("pdf").isPinnedRemote(false).build();
        Document d3 = Document.builder().id(UUID.randomUUID()).title("Doc 3").ipfsCid("Qm3").isPinnedRemote(true).build();

        when(documentRepository.findDesyncedDocuments(any())).thenReturn(new PageImpl<>(List.of(d1, d2, d3)));
        when(ipfsProperties.getMode()).thenReturn("hybrid");
        when(localKuboClient.getFileResource(eq("Qm1"), anyString())).thenReturn(new ByteArrayResource("ok".getBytes()));
        when(pinataClient.upload(any(), anyString())).thenReturn("QmP1");
        when(localKuboClient.getFileResource(eq("Qm2"), anyString())).thenThrow(new RuntimeException("Error"));

        Map<String, Object> res = ipfsMonitoringService.syncAllDesyncedToPinata();
        assertEquals(3, res.get("scanned"));
        assertEquals(1, res.get("synced"));
        assertEquals(1, res.get("failed"));

        when(ipfsProperties.getMode()).thenReturn("mock");
        d1.setIsPinnedRemote(false);
        when(documentRepository.findDesyncedDocuments(any())).thenReturn(new PageImpl<>(List.of(d1)));
        Map<String, Object> mockRes = ipfsMonitoringService.syncAllDesyncedToPinata();
        assertEquals(1, mockRes.get("synced"));
    }

    @Test
    void updateIpfsMode_blankOrNull_throwsBadRequest() {
        assertThrows(BadRequestException.class, () -> ipfsMonitoringService.updateIpfsMode(null));
        assertThrows(BadRequestException.class, () -> ipfsMonitoringService.updateIpfsMode("   "));
    }
}
