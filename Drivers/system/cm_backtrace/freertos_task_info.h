#ifndef _FREERTOS_TASK_INFO_H_
#define _FREERTOS_TASK_INFO_H_

#include "FreeRTOS.h"
#include "task.h"
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

char *vTaskName(void);
uint32_t vTaskStackSize(void);
uint32_t *vTaskStackAddr(void);

#ifdef __cplusplus
}
#endif

#endif /* _FREERTOS_TASK_INFO_H_ */
