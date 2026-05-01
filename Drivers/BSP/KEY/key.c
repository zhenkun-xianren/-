#include "key.h"
#include "system.h"
#include "stdio.h"

#ifdef OS_FREERTOS
#include "freertos.h"
#include "task.h"
#endif

#define KEY1    ((KEY1_PORT->IDR &= KEY1_PIN)!=0?1:0)
#define KEY2    ((KEY2_PORT->IDR &= KEY2_PIN)!=0?1:0)
#define KEY3    ((KEY3_PORT->IDR &= KEY3_PIN)!=0?1:0)
#define KEYPORT ((KEY1 << 0) | (KEY2 << 1) | (KEY3 << 2) |0xF8)

static uint8_t trg;
static uint8_t cout;
static uint8_t read;
static uint32_t coutTick[KEY_NUM];
static uint8_t trg_flag[KEY_NUM];
static uint32_t keyTick;

extern uint32_t Tick;

uint8_t Key_State[KEY_NUM];


void Key_Init(void)
{
    KEY_CLOCK_ENABLE();
    sys_gpio_set(KEY1_PORT,KEY1_PIN,SYS_GPIO_MODE_IN,0,0,SYS_GPIO_PUPD_PU);
    sys_gpio_set(KEY2_PORT,KEY2_PIN,SYS_GPIO_MODE_IN,0,0,SYS_GPIO_PUPD_PU);
     sys_gpio_set(KEY3_PORT,KEY3_PIN,SYS_GPIO_MODE_IN,0,0,SYS_GPIO_PUPD_PU);
}
void Key_Read(void)
{
    read = KEYPORT^0xff;
    trg = (read^cout)&read;
    cout = read;
}

void Key_Task(void *pvParameters)
{
    for(;;)
    {
        //if(Tick - keyTick < 20)return;
        //keyTick = Tick;
        vTaskDelay(20);
        Key_Read();
        for(uint8_t i = 0; i < KEY_NUM; i++)
        {
            if(trg & (0x01 << i)){
                trg_flag[i] = 1;
                coutTick[i] = Tick;
            }   
        }
        for(uint8_t i = 0; i < KEY_NUM; i++)
        {
            if(((cout & (0x01 << i)) == 0) && trg_flag[i])
            {
                if(Tick - coutTick[i] < 1000)
                {
				    Key_State[i] = KEY_CLICK;
			    }
            else{
				    Key_State[i] = KEY_PRESS;
			    }
			    trg_flag[i] = 0;
            }   
        }
    }
}
