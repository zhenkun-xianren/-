#include "freertos_task_info.h"

/* 返回当前任务名 */
char *vTaskName(void)
{
    return pcTaskGetName(xTaskGetCurrentTaskHandle());
}

/* 返回当前任务栈最小剩余空间（字节数） */
uint32_t vTaskStackSize(void)
{
    return uxTaskGetStackHighWaterMark(NULL) * sizeof(StackType_t);
}

/* FreeRTOS 没有对外提供栈起始地址，返回 NULL */
uint32_t *vTaskStackAddr(void)
{
    return NULL;
}
