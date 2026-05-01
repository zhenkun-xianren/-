#ifndef __MQ_XXX_H
#define __MQ_XXX_H

#include "main.h"



#define MQ_135_Channel ADC_ADC1_CHY0

struct MQ_XXX
{
    float mq_135;
};

void Mq_XXX_Task(void *pvParameters);
void Get_Mq_XXX_Value(void);
void MQ_XXX_Test(void);

#endif

