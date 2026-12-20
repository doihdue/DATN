package com.demo.be.service;

import com.demo.be.dto.request.ExaminationRoomRequest;
import com.demo.be.dto.response.ExaminationRoomResponse;
import com.demo.be.exception.BadRequestException;
import com.demo.be.model.ExaminationRoom;
import com.demo.be.repository.ExaminationRoomRepository;
import com.demo.be.repository.QueueTicketRepository;
import com.demo.be.repository.StaffShiftRepository;
import com.demo.be.repository.WorkScheduleRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class ExaminationRoomServiceTest {

    @Mock private ExaminationRoomRepository examinationRoomRepository;
    @Mock private WorkScheduleRepository workScheduleRepository;
    @Mock private StaffShiftRepository staffShiftRepository;
    @Mock private QueueTicketRepository queueTicketRepository;

    @InjectMocks
    private ExaminationRoomService service;

    private ExaminationRoomRequest request(String number, String type) {
        return ExaminationRoomRequest.builder().roomNumber(number).roomName("Phòng Siêu Âm 2").floor(2).roomType(type).build();
    }

    @Test
    void createRoom_normalizesNumber_andSavesType() {
        when(examinationRoomRepository.findByRoomNumberIgnoreCase("P.206")).thenReturn(Optional.empty());
        when(examinationRoomRepository.save(any(ExaminationRoom.class))).thenAnswer(inv -> {
            ExaminationRoom r = inv.getArgument(0);
            r.setId(20L);
            return r;
        });

        ExaminationRoomResponse res = service.createRoom(request(" p.206 ", "CHAN_DOAN_HINH_ANH"));

        assertThat(res.getRoomNumber()).isEqualTo("P.206");
        assertThat(res.getRoomType()).isEqualTo("CHAN_DOAN_HINH_ANH");
        assertThat(res.getInUse()).isFalse();
    }

    @Test
    void createRoom_duplicateNumber_isRejected() {
        when(examinationRoomRepository.findByRoomNumberIgnoreCase("P.101"))
                .thenReturn(Optional.of(ExaminationRoom.builder().id(1L).roomNumber("P.101").build()));

        assertThatThrownBy(() -> service.createRoom(request("p.101", "KHAM")))
                .isInstanceOf(BadRequestException.class).hasMessageContaining("đã tồn tại");
        verify(examinationRoomRepository, never()).save(any());
    }

    @Test
    void updateRoom_changingTypeOfRoomInUse_isRejected() {
        ExaminationRoom p101 = ExaminationRoom.builder().id(1L).roomNumber("P.101").roomType(null).build();
        when(examinationRoomRepository.findById(1L)).thenReturn(Optional.of(p101));
        when(examinationRoomRepository.findByRoomNumberIgnoreCase("P.101")).thenReturn(Optional.of(p101));
        when(workScheduleRepository.existsByExaminationRoomId(1L)).thenReturn(true);

        assertThatThrownBy(() -> service.updateRoom(1L, request("P.101", "XET_NGHIEM")))
                .isInstanceOf(BadRequestException.class).hasMessageContaining("không đổi được loại phòng");
        assertThat(p101.getRoomType()).isNull();
    }

    @Test
    void updateRoom_inUse_canStillRename_whenTypeUnchanged() {
        ExaminationRoom p101 = ExaminationRoom.builder().id(1L).roomNumber("P.101").roomType(null).build();
        when(examinationRoomRepository.findById(1L)).thenReturn(Optional.of(p101));
        when(examinationRoomRepository.findByRoomNumberIgnoreCase("P.110")).thenReturn(Optional.empty());
        when(examinationRoomRepository.save(any(ExaminationRoom.class))).thenAnswer(inv -> inv.getArgument(0));
        when(workScheduleRepository.existsByExaminationRoomId(1L)).thenReturn(true);

        ExaminationRoomResponse res = service.updateRoom(1L, request("P.110", "KHAM"));

        assertThat(res.getRoomNumber()).isEqualTo("P.110");
        assertThat(res.getRoomType()).isEqualTo("KHAM");   // phòng cũ chưa có loại được coi là phòng khám
        assertThat(res.getInUse()).isTrue();
    }

    @Test
    void deleteRoom_inUse_isRejected_unusedRoom_isDeleted() {
        ExaminationRoom used = ExaminationRoom.builder().id(5L).roomNumber("P.104").roomType("XET_NGHIEM").build();
        ExaminationRoom unused = ExaminationRoom.builder().id(9L).roomNumber("P.999").roomType("KHAM").build();
        when(examinationRoomRepository.findById(5L)).thenReturn(Optional.of(used));
        when(examinationRoomRepository.findById(9L)).thenReturn(Optional.of(unused));
        when(staffShiftRepository.existsByRoomId(5L)).thenReturn(true);

        assertThatThrownBy(() -> service.deleteRoom(5L)).isInstanceOf(BadRequestException.class);
        service.deleteRoom(9L);

        verify(examinationRoomRepository, never()).delete(used);
        verify(examinationRoomRepository).delete(unused);
    }

    @Test
    void getAllRooms_marksRoomsInUse() {
        ExaminationRoom p101 = ExaminationRoom.builder().id(1L).roomNumber("P.101").build();
        ExaminationRoom p999 = ExaminationRoom.builder().id(9L).roomNumber("P.999").roomType("KHAM").build();
        when(examinationRoomRepository.findAllByOrderByRoomNumberAsc()).thenReturn(List.of(p101, p999));
        when(queueTicketRepository.existsByExaminationRoomId(1L)).thenReturn(true);

        List<ExaminationRoomResponse> res = service.getAllRooms();

        assertThat(res).extracting(ExaminationRoomResponse::getInUse).containsExactly(true, false);
    }
}
