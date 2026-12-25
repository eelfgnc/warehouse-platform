import { Route, Routes } from 'react-router-dom';
import { AuditLogPage } from '../audit/AuditLogPage';
import { MANAGER_STAFF_PATH } from '../staff/paths';
import { StaffAbsencesPage } from '../staff/StaffAbsencesPage';
import { StaffDetailPage } from '../staff/StaffDetailPage';
import { StaffListPage } from '../staff/StaffListPage';
import { AreaPage } from './AreaPage';
import { NotFound } from './NotFound';

export default function ManagerArea() {
  return (
    <Routes>
      <Route index element={<AreaPage title="Warehouse manager area" areaId="manager" />} />
      <Route path="audit-log" element={<AuditLogPage />} />
      <Route path="staff" element={<StaffListPage basePath={MANAGER_STAFF_PATH} />} />
      <Route
        path="staff/:staffMemberId"
        element={<StaffDetailPage basePath={MANAGER_STAFF_PATH} />}
      />
      <Route
        path="staff/:staffMemberId/absences"
        element={<StaffAbsencesPage basePath={MANAGER_STAFF_PATH} />}
      />
      <Route path="*" element={<NotFound />} />
    </Routes>
  );
}
