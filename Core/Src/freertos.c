/* USER CODE BEGIN Header */
/**
  ******************************************************************************
  * File Name          : freertos.c
  * Description        : Code for freertos applications
  ******************************************************************************
  * @attention
  *
  * Copyright (c) 2026 STMicroelectronics.
  * All rights reserved.
  *
  * This software is licensed under terms that can be found in the LICENSE file
  * in the root directory of this software component.
  * If no LICENSE file comes with this software, it is provided AS-IS.
  *
  ******************************************************************************
  */
/* USER CODE END Header */

/* Includes ------------------------------------------------------------------*/
#include "FreeRTOS.h"
#include "task.h"
#include "main.h"
#include "cmsis_os.h"

/* Private includes ----------------------------------------------------------*/
/* USER CODE BEGIN Includes */
#include "stdio.h"
#include "queue.h"
#include "malloc.h"
#include "esp_01s.h"
#include "lcd_menu.h"
#include "key.h"
#include "timers.h"
#include "semphr.h"
#include "bmp280.h"
#include "usart.h"
#include "sht30.h"
#include "mq-xxx.h"
#include "W25Q64.h"

/* USER CODE END Includes */

/* Private typedef -----------------------------------------------------------*/
/* USER CODE BEGIN PTD */

/* USER CODE END PTD */

/* Private define ------------------------------------------------------------*/
/* USER CODE BEGIN PD */

/* USER CODE END PD */

/* Private macro -------------------------------------------------------------*/
/* USER CODE BEGIN PM */

/* USER CODE END PM */

/* Private variables ---------------------------------------------------------*/
/* USER CODE BEGIN Variables */

extern TimerHandle_t esp01s_timer;
extern SemaphoreHandle_t esp01sMutex;
extern SemaphoreHandle_t esp01sWaitSem;
extern QueueHandle_t esp01sSendQueue;
extern QueueHandle_t xSHT30Queue;
extern QueueHandle_t xBMP280Queue;
extern QueueHandle_t xQueue_Mq_XXX;
extern QueueHandle_t W25Q64_Queue;
extern TimerHandle_t xUsart3_timer;
extern SemaphoreHandle_t xUsart3ParseSemaphore;
extern TimerHandle_t xW25Q64_sendtimer;


/* USER CODE END Variables */
/* Definitions for defaultTask */
void StartDefaultTask(void *argument)
{
  /* USER CODE BEGIN 5 */

  /* Infinite loop */
  for(;;)
  {
        vTaskDelay(10);
  }
}

/* Private function prototypes -----------------------------------------------*/
/* USER CODE BEGIN FunctionPrototypes */

/* USER CODE END FunctionPrototypes */

void StartDefaultTask(void *argument);

void MX_FREERTOS_Init(void); /* (MISRA C 2004 rule 8.1) */


/**
  * @brief  FreeRTOS initialization
  * @param  None
  * @retval None
  */
void MX_FREERTOS_Init(void) {
  /* USER CODE BEGIN Init */

  /* USER CODE END Init */

  /* USER CODE BEGIN RTOS_MUTEX */
  /* add mutexes, ... */
	/* USER CODE END RTOS_MUTEX */

  /* USER CODE BEGIN RTOS_SEMAPHORES */
    xUsart3ParseSemaphore = xSemaphoreCreateBinary();
    esp01sMutex = xSemaphoreCreateMutex();
    esp01sWaitSem = xSemaphoreCreateBinary();
    xSemaphoreTake(esp01sWaitSem, 0);
    xSemaphoreTake(xUsart3ParseSemaphore, 0);
  /* add semaphores, ... */
  
  /* USER CODE END RTOS_SEMAPHORES */

  /* USER CODE BEGIN RTOS_TIMERS */
  xUsart3_timer = xTimerCreate("xUsart3_timer", pdMS_TO_TICKS(500), pdFALSE, NULL, usart3_timer_callback);
  xW25Q64_sendtimer = xTimerCreate("xW25Q64_sendtimer", pdMS_TO_TICKS(1000), pdTRUE, NULL, W25Q64_sendtimer_callback);
  /* start timers, add new ones, ... */
  /* USER CODE END RTOS_TIMERS */

  /* USER CODE BEGIN RTOS_QUEUES */
  /* add queues, ... */
  
  esp01sSendQueue =  xQueueCreate(10, sizeof(struct ESPSEND));
  xSHT30Queue = xQueueCreate(1,sizeof(struct SHT30));
  xBMP280Queue = xQueueCreate(1,sizeof(uint16_t));
  xQueue_Mq_XXX = xQueueCreate(1,sizeof(struct MQ_XXX));
  W25Q64_Queue = xQueueCreate(1,sizeof(uint8_t));
  /* USER CODE END RTOS_QUEUES */

  /* Create the thread(s) */
  /* creation of defaultTask */

  /* USER CODE BEGIN RTOS_THREADS */
  xTaskCreate(SHT30_Task, "SHT30_Task", 128, NULL, 3, NULL);
  xTaskCreate(LCD_ShowTask, "LCD_ShowTask", 512, NULL, 2, NULL);
  xTaskCreate(Key_Task, "Key_Task", 128, NULL, 3, NULL);
  xTaskCreate(BMP_Task,"BMP_Task",128,NULL,3,NULL);
  xTaskCreate(Mq_XXX_Task,"Mq_XXX_Task",128,NULL,3,NULL);
  xTaskCreate(USART3_ParseDataTask,"USART3_ParseDataTask",128,NULL,3,NULL);
  xTaskCreate(W25Q64_Task, "W25Q64_Task", 128, NULL, 4, NULL);
  
  //void Mq_XXX_Task(void *pvParameters)
  
  //void Mq_XXX_Task(void *pvParameters)
  
  
  //void W25Q64_Task(void*param)
  //void SHT30_Task(void*param)
  //BMP_Task
  //void Key_Task(void *pvParameters)
  //light_intensity_Task
  /* add threads, ... */
  /* USER CODE END RTOS_THREADS */

  /* USER CODE BEGIN RTOS_EVENTS */
  /* add events, ... */
  /* USER CODE END RTOS_EVENTS */
}

/* USER CODE BEGIN Header_StartDefaultTask */
/**
  * @brief  Function implementing the defaultTask thread.
  * @param  argument: Not used
  * @retval None
  */
/* USER CODE END Header_StartDefaultTask */


/* Private application code --------------------------------------------------*/
/* USER CODE BEGIN Application */

/* USER CODE END Application */

