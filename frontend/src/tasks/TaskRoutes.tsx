import { Route, Routes } from 'react-router-dom';
import { NotFound } from '../pages/NotFound';
import { TaskDetailPage } from './TaskDetailPage';
import { TaskListPage } from './TaskListPage';

export default function TaskRoutes() {
  return (
    <Routes>
      <Route index element={<TaskListPage />} />
      <Route path=":taskId" element={<TaskDetailPage />} />
      <Route path="*" element={<NotFound />} />
    </Routes>
  );
}
