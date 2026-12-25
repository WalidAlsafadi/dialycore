import { useEffect, useState } from "react";
import { DayBoard } from "./DayBoard";
import { PatientContext } from "./PatientSearch";
import { PatientSchedule } from "./PatientSchedule";
import { Rooms, type Room } from "./Rooms";
import { SectionHeader, TaskStatus, useTask, type StaffSectionProps } from "./shared";

export default function SchedulingSection(props: StaffSectionProps) {
  const [rooms, setRooms] = useState<Room[] | null>(null);
  const task = useTask();

  async function reload() {
    setRooms(await props.api.request<Room[]>("/schedule-rooms?limit=100"));
  }

  useEffect(() => { void task.run(reload); }, []);

  return <>
    <TaskStatus task={task} />
    <SectionHeader title="Schedule" subtitle="Patient appointments, recurring schedules and rooms." />
    <PatientContext {...props} />
    {props.patient && <PatientSchedule key={props.patient.patientId} {...props} patient={props.patient} rooms={rooms ?? []} />}
    {!props.patient && <DayBoard api={props.api} staff={props.staff} onPatient={props.onPatient} rooms={rooms ?? []} />}
    <Rooms api={props.api} staff={props.staff} rooms={rooms} reload={reload} />
  </>;
}
